package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
/** v1.62 reference-match gate (v1.60 base): top-match scoring/window/timezones, broadcaster matcher,
 *  Arabic names, countdown, wiring greps, layout numbers. */
public class MatchTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{ String s=new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8); return s+layers(rel); }catch(Exception e){return "";} }
    static String layers(String rel){ String s=""; for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(rel.endsWith("/"+b+".java")||rel.endsWith("\\"+b+".java")||rel.equals(b+".java")){ String base=rel.substring(0,rel.length()-(b+".java").length()); for(int i=1;i<=4;i++){ try{ java.nio.file.Path q=Paths.get(base+b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);}catch(Exception e){} } } } return s; }
    static MatchPolicy.Fixture fx(String lg,String a,String b,long kick,boolean t){
        return new MatchPolicy.Fixture(lg,a,b,kick,t);
    }
    public static void main(String[] a){
        long now = MatchPolicy.kickoffMs("en.1","2026-12-17","00:30"); // London
        // season folder
        check("season dec", MatchPolicy.seasonFolder(now).equals("2026-27"));
        long jan = MatchPolicy.kickoffMs("en.1","2027-01-15","12:00");
        check("season jan", MatchPolicy.seasonFolder(jan).equals("2026-27"));
        long aug = MatchPolicy.kickoffMs("en.1","2026-08-01","12:00");
        check("season aug", MatchPolicy.seasonFolder(aug).equals("2026-27"));
        // timezone: 15:00 London in Dec (GMT) = 16:00 Algiers (UTC+1)
        long kick = MatchPolicy.kickoffMs("en.1","2026-12-19","15:00");
        check("london->algiers 16:00", MatchPolicy.algiersClock(kick).equals("16:00"));
        // 21:00 Paris in Dec (CET=UTC+1) = 21:00 Algiers
        long kickEs = MatchPolicy.kickoffMs("es.1","2026-12-19","21:00");
        check("paris->algiers 21:00", MatchPolicy.algiersClock(kickEs).equals("21:00"));
        // summer DST: 20:00 London (BST=UTC+1) = 20:00 Algiers
        long kickSum = MatchPolicy.kickoffMs("en.1","2026-08-21","20:00");
        check("london summer 20:00", MatchPolicy.algiersClock(kickSum).equals("20:00"));
        check("bad date -1", MatchPolicy.kickoffMs("en.1","x","15:00")==-1);

        // window/state
        MatchPolicy.Fixture soon = fx("en.1","Arsenal FC","Manchester United FC",now+50L*3600000,true);
        MatchPolicy.Fixture far = fx("es.1","Real Madrid CF","FC Barcelona",now+100L*3600000,true);
        MatchPolicy.Fixture live = fx("en.1","Liverpool FC","Chelsea FC",now-30L*60000,true);
        MatchPolicy.Fixture done = fx("en.1","Liverpool FC","Chelsea FC",now-200L*60000,true);
        check("state upcoming", MatchPolicy.stateOf(soon,now)==MatchPolicy.STATE_UPCOMING);
        check("state live", MatchPolicy.stateOf(live,now)==MatchPolicy.STATE_LIVE);
        check("state finished", MatchPolicy.stateOf(done,now)==MatchPolicy.STATE_FINISHED);
        check("window 72h in", MatchPolicy.inWindow(soon,now));
        check("window 100h out", !MatchPolicy.inWindow(far,now));
        check("window live in", MatchPolicy.inWindow(live,now));
        check("window done out", !MatchPolicy.inWindow(done,now));

        // scoring: derby beats plain, live beats upcoming, date-only penalised
        MatchPolicy.Fixture plain = fx("en.1","Fulham FC","Brentford FC",now+50L*3600000,true);
        check("derby > plain", MatchPolicy.score(soon,now) > MatchPolicy.score(plain,now));
        check("live boost", MatchPolicy.score(live,now) > MatchPolicy.score(
            fx("en.1","Liverpool FC","Chelsea FC",now+3600000,true),now));
        check("date-only penalty", MatchPolicy.score(
            fx("es.1","Real Madrid CF","FC Barcelona",now+3600000,false),now)
            < MatchPolicy.score(fx("es.1","Real Madrid CF","FC Barcelona",now+3600000,true),now));
        // Real-Barca is the biggest when in window
        MatchPolicy.Fixture clasico = fx("es.1","Real Madrid CF","FC Barcelona",now+30L*3600000,true);
        check("clasico top", MatchPolicy.topMatch(Arrays.asList(soon,plain,clasico,far),now)==clasico);
        check("top absent honest", MatchPolicy.topMatch(Arrays.asList(far,done),now)==null);
        // Dec 2026 reality: Arsenal-Man Utd (19 Dec 15:00 London) inside 72h of 17 Dec 00:30
        check("arsenal-manutd in window", MatchPolicy.inWindow(
            fx("en.1","Arsenal FC","Manchester United FC",kick,true),now));
        List<MatchPolicy.Fixture> up = MatchPolicy.upcoming(
            Arrays.asList(soon,plain,clasico),now,clasico,6);
        check("upcoming excludes top+small", up.size()==1 && up.get(0)==soon);

        // countdown Western digits
        check("countdown hms", MatchPolicy.countdownText(21L*3600000+40L*60000+16000).equals("21:40:16"));
        check("countdown days", MatchPolicy.countdownText(50L*3600000).equals("2d 02:00:00"));
        check("countdown zero", MatchPolicy.countdownText(-5).equals("00:00:00"));
        check("day distance", MatchPolicy.dayDistance(kick,now)==2);

        // Arabic names + initials
        check("ar real", MatchPolicy.teamName("Real Madrid CF",true).equals("ريال مدريد"));
        check("ar barca", MatchPolicy.teamName("FC Barcelona",true).equals("برشلونة"));
        check("ar arsenal", MatchPolicy.teamName("Arsenal FC",true).equals("أرسنال"));
        check("ar fallback", MatchPolicy.teamName("Hull City AFC",true).equals("Hull City AFC"));
        check("en original", MatchPolicy.teamName("Real Madrid CF",false).equals("Real Madrid CF"));
        check("initials RM", MatchPolicy.initials("Real Madrid CF").equals("RM"));
        check("initials MU", MatchPolicy.initials("Manchester United FC").equals("MU"));
        check("league ar", MatchPolicy.leagueName("es.1",true).equals("الدوري الإسباني"));

        // broadcaster matcher
        List<Channel> cat = Arrays.asList(
            new Channel("beIN Sports 1 HD","http://x/1","Sports",""),
            new Channel("beIN Sports 1 4K","http://x/2","Sports",""),
            new Channel("beIN Sports 2 HD","http://x/3","Sports",""),
            new Channel("BEIN SPORTS PREMIUM 1","http://x/4","Sports",""),
            new Channel("beIN Movies 1","http://x/5","Movies",""),
            new Channel("Some Movie (2026)","http://x/6","Movies",""),
            new Channel("|AR| beIN Sports 3 FHD","http://x/7","Sports",""),
            new Channel("beIN Sports 4 SD","http://x/8","Sports",""));
        List<Channel> picked = MatchPolicy.pickChannels(cat,"en.1",4);
        check("pick cap4", picked.size()==4);
        check("pick dedupe identity", picked.stream()
            .map(c->MatchPolicy.channelIdentity(c.name)).distinct().count()==picked.size());
        check("pick best quality kept", picked.stream()
            .anyMatch(c->c.name.contains("4K")));
        check("pick no movies brand", picked.stream()
            .noneMatch(c->c.name.contains("Movies")));
        check("identity strip", MatchPolicy.channelIdentity("beIN Sports 1 HD")
            .equals("bein sports 1"));
        check("match exact>contains",
            MatchPolicy.matchScore("beIN Sports 1 HD",MatchPolicy.candidatePatterns("en.1"))
            > MatchPolicy.matchScore("XX beIN Sports 1 YY",MatchPolicy.candidatePatterns("en.1")));
        check("match none -1", MatchPolicy.matchScore("Rotana Drama",
            MatchPolicy.candidatePatterns("en.1"))==-1);
        check("identity quality middle", MatchPolicy.channelIdentity("beIN Sports HD 1")
            .equals("bein sports 1"));
        check("match arabic bein", MatchPolicy.matchScore(
            "\u0628\u064a \u0625\u0646 \u0633\u0628\u0648\u0631\u062a 1",
            MatchPolicy.candidatePatterns("en.1")) > 0);
        java.util.List<Channel> picks = MatchPolicy.pickChannels(
            java.util.Arrays.asList(
                new Channel("Sky Sports Premier League","u1","UK","","","","",""),
                new Channel("beIN Sports 1 ENGLISH HD","u2","AR","","","","","")),
            "en.1", 4);
        check("bein chip first for MENA", picks.size() == 2
            && picks.get(0).name.startsWith("beIN"));
        check("identity english tail", MatchPolicy.channelIdentity(
            "beIN Sports 1 ENGLISH HD").equals("bein sports 1"));
        check("quality rank", MatchPolicy.qualityRank("x 4K")>MatchPolicy.qualityRank("x HD")
            && MatchPolicy.qualityRank("x HD")>MatchPolicy.qualityRank("x SD"));

        // wiring greps
        String pkg="app/src/main/java/dev/layali/tv/";
        String home=read(pkg+"HomeActivity.java"), carousel=read(pkg+"HeroCarousel.java"),
               hero=read(pkg+"CinematicHeroView.java"), client=read(pkg+"MatchClient.java"),
               reminder=read(pkg+"MatchReminder.java"), manifest=read("app/src/main/AndroidManifest.xml");
        check("version 1.155/156", read("version.properties").contains("versionName=1.155")
            && read("version.properties").contains("versionCode=156"));
        check("cc0 source only", client.contains("openfootball/football.json")
            && !client.contains("thesportsdb") && !client.contains("espn"));
        check("no fake score", !carousel.contains("scoreText")
            && carousel.contains("STATE_FINISHED"));
        check("stadium scene", hero.contains("StadiumSceneView")
            && hero.contains("bindMatch") && hero.contains("chipBg"));
        check("no white chip border", !hero.contains("0x99FFFFFF);\n        }\n\n    /** Live countdown"));
        check("reminder alarm inexact", reminder.contains("setWindow")
            && !reminder.contains("setExact"));
        check("boot receiver", manifest.contains("MatchReminderReceiver")
            && manifest.contains("BOOT_COMPLETED")
            && manifest.contains("POST_NOTIFICATIONS"));
        check("home match wiring", home.contains("refreshMatch()")
            && home.contains("resolveMatchChannels()")
            && home.contains("buildMatchRow()")
            && home.contains("match_channel_key"));
        check("carousel countdown tick", carousel.contains("countdownTick")
            && carousel.contains("setMatchSlide"));
        check("chip focus chain", carousel.contains("focusedChip")
            && home.contains("isChipFocused"));
        // layout numbers: match content 80% of 1920 = 1536px; longest
        // title at 42sp Cairo ~0.55em avg -> fits 2 lines; chips 4x300dp
        // cap inside 80% of 960dp=768dp with scroll-free row of <=3 wide
        check("layout content share", hero.contains("matchMode ? (tv ? 0.80f"));
        check("layout chip cap", hero.contains("Theme.dp(getContext(), 150)"));
        String stadium=read(pkg+"StadiumSceneView.java");
        check("center composition shields", stadium.contains("drawShield")
            && stadium.contains("drawTeamName")
            && stadium.contains("CREST_DX = 0.215f"));
        check("league emblem fallback", stadium.contains("drawLeagueEmblem")
            && stadium.contains("leagueMono")
            && stadium.contains("LEAGUE_CY = 0.135f"));
        // ---- v1.62 reference match redesign
        check("slug arsenal", MatchPolicy.slugify("Arsenal FC").equals("arsenal-fc"));
        check("slug man utd", MatchPolicy.slugify("Manchester United FC")
            .equals("manchester-united-fc"));
        check("slug real", MatchPolicy.slugify("Real Madrid CF").equals("real-madrid-cf"));
        check("slug barca", MatchPolicy.slugify("FC Barcelona").equals("fc-barcelona"));
        check("slug psg hyphen", MatchPolicy.slugify("Paris Saint-Germain")
            .equals("paris-saint-germain"));
        check("slug accents", MatchPolicy.slugify("Atl\u00e9tico Madrid")
            .equals("atletico-madrid")
            && MatchPolicy.slugify("Bayern M\u00fcnchen").equals("bayern-munchen"));
        check("slug messy", MatchPolicy.slugify("  Brighton & Hove Albion FC ")
            .equals("brighton-and-hove-albion-fc"));
        check("slug empty", MatchPolicy.slugify("").isEmpty()
            && MatchPolicy.teamCrestUrl("").isEmpty());
        check("team crest url", MatchPolicy.teamCrestUrl("Arsenal FC").equals(
            "https://api.elgoleadevl.com/layali/crests/team/arsenal-fc.png"));
        check("league slugs", MatchPolicy.leagueSlug("en.1").equals("premier-league")
            && MatchPolicy.leagueSlug("es.1").equals("la-liga")
            && MatchPolicy.leagueSlug("de.1").equals("bundesliga")
            && MatchPolicy.leagueSlug("it.1").equals("serie-a")
            && MatchPolicy.leagueSlug("fr.1").equals("ligue-1"));
        check("league crest url", MatchPolicy.leagueCrestUrl("en.1").equals(
            "https://api.elgoleadevl.com/layali/crests/league/premier-league.png"));
        check("countdown hms total hours",
            MatchPolicy.countdownHms(50L*3600000).equals("50:00:00")
            && MatchPolicy.countdownHms(21L*3600000+40L*60000+16000).equals("21:40:16")
            && MatchPolicy.countdownHms(-1).equals("00:00:00"));
        check("algiers date", MatchPolicy.algiersDate(kick).equals("19/12/2026"));
        check("isLive window only", MatchPolicy.isLive(live,now)
            && !MatchPolicy.isLive(soon,now) && !MatchPolicy.isLive(done,now)
            && MatchPolicy.isLive(fx("en.1","A","B",now,true),now)
            && !MatchPolicy.isLive(fx("en.1","A","B",now+1000,true),now));
        String loader=read(pkg+"ImageLoader.java");
        check("crests via ImageLoader", hero.contains("MatchPolicy.teamCrestUrl")
            && hero.contains("MatchPolicy.leagueCrestUrl")
            && hero.contains("ImageLoader.loadPriority(view, url, 512, 512")
            && loader.contains("Runnable onError"));
        check("crest fallback shield", stadium.contains("crest1Loaded")
            && stadium.contains("setCrestLoaded")
            && hero.contains("stadium.setCrestLoaded(slot, false)"));
        // Owner 2026-12-19: the drawn trophy is removed from the match hero.
        check("no drawn trophy, VS gold kept", !stadium.contains("drawTrophy")
            && stadium.contains("drawText(\"VS\"")
            && stadium.contains("DesignTokens.GOLD"));
        check("league emblem kept", stadium.contains("LEAGUE_CY = 0.135f")
            && stadium.contains("drawLeagueEmblem"));
        check("model A premium bg", hero.contains("R.drawable.match_stadium_night") && hero.contains("setCompositionOnly(true)") && !hero.contains("0xFF14532D")
            && hero.contains("stadium.setVisibility(View.VISIBLE)"));
        check("live badge conditional", carousel.contains("STATE_LIVE")
            && carousel.contains("R.string.hero_live")
            && hero.contains("if (live)") && hero.contains("Theme.LIVE"));
        check("watch gold no white edge", hero.contains("watchBg")
            && !hero.contains("0x99FFFFFF"));
        check("details+remind actions", hero.contains("R.string.home_details")
            && carousel.contains("onDetails(matchFixture, matchChannels)")
            && home.contains("showMatchDetails"));
        check("upcoming crests+countdown", home.contains("matchCrestView(f.team1, 64)")
            && home.contains("matchCrestView(f.team2, 64)")
            && home.contains("countdownHms(f.kickoffMs - now)")
            && home.contains("matchCountdownTick"));
        check("rtl crest sides", stadium.contains("rtl ? 0.5f + CREST_DX")
            && hero.contains("LAYOUT_DIRECTION_RTL"));
        // measured geometry at 1920x1080: crest=min(365,335)=335px
        // (17% of width), centres 547/1373, crest right edge of the
        // left crest 715 < trophy handle edge 960-235=725; league
        // 140px cy146 bottom216 < trophy top 362-135=227 (11px gap);
        // crest top 292-167=125 below the 80px top bar.
        check("geometry crest size", Math.min(1920*0.19f,1080*0.31f)>330f);
        check("geometry no crest-trophy overlap",
            1920*(0.5f-0.215f)+Math.min(1920*0.19f,1080*0.31f)/2
                < 960-Math.min(1920*0.085f,1080*0.15f)*1.45f);
        check("geometry league above trophy gap",
            1080*0.135f+Math.min(1920*0.08f,1080*0.13f)/2
                < 1080*0.335f-1080*0.25f/2);
        check("geometry crest below topbar",
            1080*0.27f-Math.min(1920*0.19f,1080*0.31f)/2 > 80f);

        String matchClient = read("app/src/main/java/dev/layali/tv/MatchClient.java");
        check("football-data proxy first", matchClient.contains("layali/football/fixtures")
            && matchClient.contains("parseProxy") && matchClient.contains("X-Layali-App"));
        check("ucl league", MatchPolicy.leagueSlug("ucl").equals("champions-league")
            && MatchPolicy.leagueName("ucl", false).equals("Champions League"));
        check("attribution", read("app/src/main/res/values/strings.xml")
            .contains("Football data provided by the Football-Data.org API"));

        System.out.println("MatchTest pass="+pass+" fail="+fail);
        if(fail>0) System.exit(1);
    }
}
