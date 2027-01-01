package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Honest Stremio verdict (owner 2027-01-01, MediaFusion measured empty). */
public class StremioPolicyTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{return new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8);}catch(Exception e){return "";} }
    public static void main(String[] a){
        check("zero catalogs is stream-only, never OK",
            StremioPolicy.verdict(0,false,"https://mediafusion.elfhosted.com")==StremioPolicy.STREAM_ONLY);
        check("catalogs is OK", StremioPolicy.verdict(3,false,"https://x.example")==StremioPolicy.OK);
        check("config required without segment",
            StremioPolicy.verdict(3,true,"https://x.example")==StremioPolicy.NEEDS_CONFIG);
        check("config required with segment passes",
            StremioPolicy.verdict(3,true,"https://x.example/abc123")==StremioPolicy.OK);
        check("configured manifest keeps config",
            StremioPolicy.normalizeBase("https://x.example/abc123/manifest.json").equals("https://x.example/abc123"));
        check("stremio scheme configured link accepted",
            StremioPolicy.normalizeBase("stremio://x.example/abc123/manifest.json").equals("https://x.example/abc123")
            && StremioPolicy.acceptable("stremio://x.example/abc123/manifest.json"));
        check("plain manifest strips suffix",
            StremioPolicy.normalizeBase("https://mediafusion.elfhosted.com/manifest.json")
                .equals("https://mediafusion.elfhosted.com"));
        check("configure page maps to its config base",
            StremioPolicy.normalizeBase("https://x.example/abc123/configure").equals("https://x.example/abc123"));
        check("garbage rejected", !StremioPolicy.acceptable("not a link") && !StremioPolicy.acceptable(""));
        check("no-stream recognised", StremioPolicy.isNoStream("no-stream") && !StremioPolicy.isNoStream("HTTP 404"));
        check("torrent-only recognised", StremioPolicy.isTorrentOnly("torrent-only"));
        String form = read("app/src/main/java/dev/layali/tv/SourceFormView.java");
        check("test uses honest verdict", form.contains("StremioPolicy.verdict")
            && form.contains("R.string.stremio_stream_only"));
        String player = read("app/src/main/java/dev/layali/tv/PlayerActivityLayer3.java");
        check("player explains resolve codes", player.contains("R.string.stremio_no_stream")
            && player.contains("R.string.stremio_torrent_only"));
        // v1.149: torrent direct-only, play stub, ask-before-switch, remembered server
        String gradle = read("app/build.gradle");
        check("torrent lib direct only", gradle.contains("directImplementation 'org.libtorrent4j")
            && !gradle.contains("playImplementation 'org.libtorrent4j")
            && !gradle.contains("\n    implementation 'org.libtorrent4j"));
        check("play torrent stub honest", read("app/src/play/java/dev/layali/tv/TorrentEngine.java")
            .contains("torrent-only"));
        check("ask before switch", player.contains("player_server_switch_msg")
            && player.contains("switchToAlternativeAsk"));
        check("manual server remembered by label", player.contains("trackChoice(c.key(), 77)")
            && player.contains("saveTrackChoice(cur.key(), 77"));
        System.out.println("StremioPolicyTest "+pass+"/"+(pass+fail));
        if(fail>0) System.exit(1);
    }
}
