package dev.layali.tv;
import java.util.*;
/** v1.44: six settings engines + tombstone/field merge + device body. */
public class EnginesTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    public static void main(String[] a){
        // autorefresh windows
        check("refresh 6h", SettingsPolicy.refreshWindowMs(0)==6L*3600*1000);
        check("refresh 12h", SettingsPolicy.refreshWindowMs(1)==12L*3600*1000);
        check("refresh daily", SettingsPolicy.refreshWindowMs(2)==24L*3600*1000);
        check("refresh manual", SettingsPolicy.refreshWindowMs(3)==-1L);
        long now=100L*3600*1000;
        check("fresh inside 12h", FreshnessPolicy.isFresh(now-7L*3600*1000, now, SettingsPolicy.refreshWindowMs(1)));
        check("stale inside 6h window", !FreshnessPolicy.isFresh(now-7L*3600*1000, now, SettingsPolicy.refreshWindowMs(0)));
        check("manual never auto", FreshnessPolicy.isFresh(1, now, -1L));
        check("manual plan empty with snapshot",
            FreshnessPolicy.refreshPlan(new long[]{1}, now, false, true, -1L).isEmpty());
        check("manual plan loads without snapshot",
            FreshnessPolicy.refreshPlan(new long[]{1}, now, false, false, -1L).size()==1);
        check("forced refresh ignores window",
            FreshnessPolicy.refreshPlan(new long[]{now}, now, true, true, -1L).size()==1);
        // sleep default / health / resume / volnorm / radio
        check("sleepdef off", SettingsPolicy.sleepDefaultMin(0)==0);
        check("sleepdef 45", SettingsPolicy.sleepDefaultMin(3)==45);
        check("sleepdef wraps", SettingsPolicy.sleepDefaultMin(6)==0);
        check("health modes", SettingsPolicy.healthBehaviour(0)==0
            && SettingsPolicy.healthBehaviour(1)==1 && SettingsPolicy.healthBehaviour(2)==2);
        check("resume modes", SettingsPolicy.resumeMode(2)==SettingsPolicy.RESUME_ASK);
        check("volnorm on=1", SettingsPolicy.volNormOn(1) && !SettingsPolicy.volNormOn(0));
        check("radiohome on=0", SettingsPolicy.radioHomeOn(0) && !SettingsPolicy.radioHomeOn(1));
        check("radio by source", SettingsPolicy.isRadioChannel("x", FreeCatalog.RADIO_LABEL));
        check("radio by group", SettingsPolicy.isRadioChannel("\u0631\u0627\u062f\u064a\u0648 \u00b7 DZ", ""));
        check("not radio", !SettingsPolicy.isRadioChannel("beIN Sports", "src"));
        // tombstones
        check("tomb wins equal", SbMerge.tombstoneWins(100, 100));
        check("newer edit resurrects", !SbMerge.tombstoneWins(100, 101));
        check("no tomb", !SbMerge.tombstoneWins(0, 50));
        SbMerge.Record dead=new SbMerge.Record(); dead.profileId="p1"; dead.updatedAt=90;
        SbMerge.Record alive=new SbMerge.Record(); alive.profileId="p2"; alive.updatedAt=90;
        SbMerge.Record reborn=new SbMerge.Record(); reborn.profileId="p1"; reborn.updatedAt=110;
        Map<String,Long> tombs=new HashMap<>(); tombs.put("p1",100L);
        List<SbMerge.Record> kept=SbMerge.filterTombstoned(Arrays.asList(dead,alive), tombs);
        check("filter drops dead keeps alive", kept.size()==1 && kept.get(0)==alive);
        check("filter keeps reborn", SbMerge.filterTombstoned(
            Collections.singletonList(reborn), tombs).size()==1);
        Map<String,Long> u=SbMerge.unionTombs(tombs, Collections.singletonMap("p1",120L));
        check("union tombs newest", u.get("p1")==120L);
        // field merge
        check("field newer wins", SbMerge.fieldWins(200,100));
        check("field tie keeps local", !SbMerge.fieldWins(100,100));
        check("field older loses", !SbMerge.fieldWins(50,100));
        // device body + not-activated detection
        String body=SbClient.deviceBody("id-1","IRIS TV","tv","1.44");
        check("device body", body.contains("\"p_device_id\":\"id-1\"")
            && body.contains("\"p_kind\":\"tv\""));
        SbClient.Resp r=new SbClient.Resp(); r.code=404; r.body="{}";
        check("404 not activated", SbClient.notActivated(r));
        r.code=200; check("200 activated", !SbClient.notActivated(r));
        r.code=400; r.body="{\"code\":\"PGRST202\"}";
        check("PGRST202 not activated", SbClient.notActivated(r));
        System.out.println("EnginesTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
