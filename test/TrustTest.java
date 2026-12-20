package dev.layali.tv;
import java.util.*;
public class TrustTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL "+n);} }
    public static void main(String[] a){
        check("sceneOnly unproven blocked", !TrustPolicy.sceneOnlyAllowed(false,false,true));
        check("sceneOnly proven allowed", TrustPolicy.sceneOnlyAllowed(true,false,true));
        check("sceneOnly match allowed", TrustPolicy.sceneOnlyAllowed(false,true,true));
        check("sceneOnly no rows blocked", !TrustPolicy.sceneOnlyAllowed(true,false,false));
        check("surface repair invisible", TrustPolicy.needsSurfaceRepair(true,false,1f,100,100));
        check("surface repair alpha", TrustPolicy.needsSurfaceRepair(true,true,0f,100,100));
        check("surface ok", !TrustPolicy.needsSurfaceRepair(true,true,1f,100,100));
        check("focus invisible", !TrustPolicy.focusVisible(true,false,1f,10,10,true));
        check("focus visible", TrustPolicy.focusVisible(true,true,1f,10,10,true));
        check("migration transient degraded", TrustPolicy.effectiveSourceState(2,1000,2000,"refresh-failed",3000)==4);
        check("migration empty degraded", TrustPolicy.effectiveSourceState(2,0,2000,"empty-kept",3000)==4);
        check("one transient degraded", TrustPolicy.sourceStateAfterFailure(1,TrustPolicy.FAIL_TRANSIENT,1)==4);
        check("three transient disconnected", TrustPolicy.sourceStateAfterFailure(4,TrustPolicy.FAIL_TRANSIENT,3)==2);
        check("local degraded", TrustPolicy.sourceStateAfterFailure(1,TrustPolicy.FAIL_LOCAL,5)==4);
        check("expired", TrustPolicy.sourceStateAfterFailure(1,TrustPolicy.FAIL_EXPIRED,1)==3);
        check("degraded visible", !TrustPolicy.sourceHidesChannels(4));
        check("disconnected hides", TrustPolicy.sourceHidesChannels(2));
        check("ring degraded amber", HomePolicy.sourceRingState(new int[]{1,4})==HomePolicy.RING_AMBER);
        check("ring some down amber", HomePolicy.sourceRingState(new int[]{1,2})==HomePolicy.RING_AMBER);
        check("ring all down red", HomePolicy.sourceRingState(new int[]{2,3})==HomePolicy.RING_RED);
        check("match partial keep", TrustPolicy.matchMergeDecision(true,false,1,4)==TrustPolicy.MATCH_KEEP);
        check("match complete zero clear", TrustPolicy.matchMergeDecision(true,true,0,4)==TrustPolicy.MATCH_CLEAR);
        check("match new fixture clear", TrustPolicy.matchMergeDecision(false,true,0,4)==TrustPolicy.MATCH_CLEAR);
        check("match replace bigger", TrustPolicy.matchMergeDecision(true,false,4,2)==TrustPolicy.MATCH_REPLACE);
        check("token bein10 not 1", !TrustPolicy.tokenContains("bein sports 10","bein sports 1"));
        check("token bein1", TrustPolicy.tokenContains("bein sports 1 hd","bein sports 1"));
        check("stadium url arsenal", MatchPolicy.stadiumBackdropUrl("Arsenal FC").equals("https://api.elgoleadevl.com/layali/stadium/team/arsenal-fc.jpg?team=Arsenal%20FC"));
        check("stadium url empty", MatchPolicy.stadiumBackdropUrl("").isEmpty());
        check("rtl left next", TrustPolicy.posterDelta(true,true)==1);
        check("rtl right prev", TrustPolicy.posterDelta(true,false)==-1);
        check("ltr right next", TrustPolicy.posterDelta(false,false)==1);
        check("ltr left prev", TrustPolicy.posterDelta(false,true)==-1);
        check("resident lowend budget", TrustPolicy.residentCap(true,1600)==45000);
        check("resident rollback old", TrustPolicy.residentBudget(true,1600,true)==60000);
        check("image cache lowend", TrustPolicy.imageCacheBytes(192L*1024*1024,true)<=8*1024*1024);
        check("codec decoding permanent", StreamErrors.classify(0,"ERROR_CODE_DECODING_FAILED")==StreamErrors.Kind.PERMANENT_CODEC);
        check("container malformed permanent", StreamErrors.classify(0,"ERROR_CODE_PARSING_CONTAINER_MALFORMED")==StreamErrors.Kind.PERMANENT_CODEC);
        check("audio track permanent", StreamErrors.classify(0,"ERROR_CODE_AUDIO_TRACK_INIT_FAILED")==StreamErrors.Kind.PERMANENT_CODEC);
        check("limit 429", StreamErrors.classify(429,"")==StreamErrors.Kind.LIMIT);
        check("limit not permanent", !StreamErrors.isPermanent(StreamErrors.Kind.LIMIT));
        check("auth permanent", StreamErrors.isPermanent(StreamErrors.classify(403,"")));
        check("network transient", StreamErrors.classify(0,"ERROR_CODE_IO_NETWORK_CONNECTION_FAILED")==StreamErrors.Kind.TRANSIENT);
        check("diag codec agrees", "codec".equals(DiagPolicy.classifyStreamError("ERROR_CODE_DECODING_FAILED","",0)));
        Map<String,Integer> c=new HashMap<>(); c.put("ui.blackWindow",1);
        check("diag black error", DiagPolicy.status("ui",c)==DiagPolicy.ERROR);
        c.clear(); c.put("app.sourceDegraded",4);
        check("diag partial warn", DiagPolicy.status("app",c)==DiagPolicy.WARN);
        c.clear(); c.put("ui.anrSuspect",1);
        check("diag anr error", DiagPolicy.status("ui",c)==DiagPolicy.ERROR);
        int[] self=DiagPolicy.selfTest();
        check("diag selftest", self[1]==0);

        // AUDIT-001..005 gate: source-level invariants.
        try {
            java.io.File rootF = null;
            for (String cand : new String[]{System.getProperty("user.dir"),
                    "D:/App/layali", "D:/App/ITPV ELGOLEA"}) {
                java.io.File f = new java.io.File(cand, "app/build.gradle");
                if (f.isFile()) { rootF = new java.io.File(cand); break; }
            }
            check("audit root found", rootF != null);
            if (rootF != null) {
                String gradle = new String(java.nio.file.Files.readAllBytes(
                        new java.io.File(rootF, "app/build.gradle").toPath()), "UTF-8");
                String manifest = new String(java.nio.file.Files.readAllBytes(
                        new java.io.File(rootF, "app/src/main/AndroidManifest.xml").toPath()), "UTF-8");
                String db = new String(java.nio.file.Files.readAllBytes(new java.io.File(rootF,
                        "app/src/main/java/dev/layali/tv/CatalogDb.java").toPath()), "UTF-8");
                java.util.regex.Matcher gm = java.util.regex.Pattern
                        .compile("versionCode\\s+(\\d+)").matcher(gradle);
                java.util.regex.Matcher mm = java.util.regex.Pattern
                        .compile("android:versionCode=\"(\\d+)\"").matcher(manifest);
                check("audit001 versionCode unified",
                        gm.find() && mm.find() && gm.group(1).equals(mm.group(1)));
                java.util.regex.Matcher gn = java.util.regex.Pattern
                        .compile("versionName\\s+'([^']+)'").matcher(gradle);
                java.util.regex.Matcher mn = java.util.regex.Pattern
                        .compile("android:versionName=\"([^\"]+)\"").matcher(manifest);
                check("audit001 versionName unified",
                        gn.find() && mn.find() && gn.group(1).equals(mn.group(1)));
                check("audit002 statement closed twice",
                        db.split("ins\\.close\\(\\)", -1).length - 1 >= 2);
                check("audit003 index writable only", db.contains("db.isReadOnly()"));
                check("audit004 single pass", !db.contains("loadRepresentativesPass"));
                check("audit005 boot receiver split",
                        manifest.contains(".MatchBootReceiver")
                        && manifest.contains(".MatchReminderReceiver"));
                int ri = manifest.indexOf(".MatchReminderReceiver");
                check("audit005 reminder not exported",
                        ri >= 0 && manifest.substring(ri, Math.min(manifest.length(), ri + 200))
                                .contains("android:exported=\"false\""));

                String store = new String(java.nio.file.Files.readAllBytes(new java.io.File(rootF,
                        "app/src/main/java/dev/layali/tv/Store.java").toPath()), "UTF-8");
                String catalog = new String(java.nio.file.Files.readAllBytes(new java.io.File(rootF,
                        "app/src/main/java/dev/layali/tv/Catalog.java").toPath()), "UTF-8");
                String account = new String(java.nio.file.Files.readAllBytes(new java.io.File(rootF,
                        "app/src/main/java/dev/layali/tv/AccountActivity.java").toPath()), "UTF-8");
                String appNav = new String(java.nio.file.Files.readAllBytes(new java.io.File(rootF,
                        "app/src/main/java/dev/layali/tv/AppNav.java").toPath()), "UTF-8");
                check("council kids cached", store.contains("kidsCacheRaw"));
                check("council publish throttled", catalog.contains("lastProgressivePublishMs"));
                check("council diag shortcut", account.contains("DiagActivity.class"));
                check("council kids gate", account.contains("kidsGate"));
                check("council sources hidden", !account.contains("acct_sources_status"));
                check("council profile letter", appNav.contains("currentProfileName()"));
            }
        } catch (Exception e) {
            check("audit gate readable: " + e, false);
        }
        System.out.println("TrustTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
