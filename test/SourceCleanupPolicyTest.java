package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Bulk source cleanup + fail-3 alert (owner 2026-12-31). */
public class SourceCleanupPolicyTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{return new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8);}catch(Exception e){return "";} }
    public static void main(String[] a){
        long now = 1_800_000_000_000L;
        check("connected never offered", SourceCleanupPolicy.classify(true,1,0,0,now)==SourceCleanupPolicy.NONE);
        check("unknown never offered", SourceCleanupPolicy.classify(true,0,0,0,now)==SourceCleanupPolicy.NONE);
        check("disabled never offered", SourceCleanupPolicy.classify(false,2,9,0,now)==SourceCleanupPolicy.NONE);
        check("disconnected is dead", SourceCleanupPolicy.classify(true,2,1,0,now)==SourceCleanupPolicy.DEAD);
        check("3 fails is failed", SourceCleanupPolicy.classify(true,4,3,0,now)==SourceCleanupPolicy.FAILED);
        check("2 fails not failed", SourceCleanupPolicy.classify(true,4,2,0,now)==SourceCleanupPolicy.NONE);
        check("expired state", SourceCleanupPolicy.classify(true,3,0,0,now)==SourceCleanupPolicy.EXPIRED);
        check("past expiry", SourceCleanupPolicy.classify(true,2,0,now-1,now)==SourceCleanupPolicy.EXPIRED);
        check("connected past expiry kept", SourceCleanupPolicy.classify(true,1,0,now-1,now)==SourceCleanupPolicy.NONE);
        check("alert at 3", SourceCleanupPolicy.needsAlert(3) && !SourceCleanupPolicy.needsAlert(2));
        String form = read("app/src/main/java/dev/layali/tv/SourceFormView.java");
        check("type dropdown present", form.contains("showTypeDropdown"));
        String act = read("app/src/main/java/dev/layali/tv/SourcesActivity.java");
        check("dots focusable+clickable", act.contains("dots.setFocusable(true)") && act.contains("dots.setOnClickListener"));
        check("long press opens actions", act.contains("setOnLongClickListener"));
        check("bulk delete present", act.contains("showBulkDelete"));
        check("fail alert present", act.contains("maybeFailAlert"));
        System.out.println("SourceCleanupPolicyTest "+pass+"/"+(pass+fail));
        if(fail>0) System.exit(1);
    }
}
