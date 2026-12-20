package dev.layali.tv;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
/** Diagnostic-report fixes: parse cap/cancel, fingerprint no-rewrite, freshness. */
public class ReportFixTest {
    private static int pass, fail;
    private static void check(String n, boolean ok){ if(ok)pass++; else{fail++;System.out.println("FAIL "+n);} }
    private static BufferedReader big(int n){
        StringBuilder sb=new StringBuilder("#EXTM3U\n");
        for(int i=0;i<n;i++) sb.append("#EXTINF:-1 group-title=\"G\",Ch ").append(i).append("\nhttp://x/").append(i).append("\n");
        return new BufferedReader(new StringReader(sb.toString()));
    }
    public static void main(String[] a) throws Exception {
        List<Channel> l = M3uParser.parse(big(100), 1000, System.currentTimeMillis()+60000, ()->false);
        check("parse under cap ok", l.size()==100);
        boolean capped=false;
        try { M3uParser.parse(big(20000), 100000, System.currentTimeMillis()-1, ()->false); }
        catch (IOException e){ capped="parse-cap".equals(e.getMessage()); }
        check("parse deadline cap throws", capped);
        boolean cancelled=false;
        try { M3uParser.parse(big(20000), 100000, 0L, ()->true); }
        catch (IOException e){ cancelled="parse-cancelled".equals(e.getMessage()); }
        check("parse trim cancel throws", cancelled);
        check("unchanged fingerprint no rewrite", RefreshPolicy.unchanged(61457L*1024, 12345L, 61457L*1024, 12345L));
        check("changed size rewrites", !RefreshPolicy.unchanged(100, 1, 101, 1));
        check("changed crc rewrites", !RefreshPolicy.unchanged(100, 1, 100, 2));
        long now=1_800_000_000_000L, h=3600_000L;
        check("sync refresh inside window zero work",
            FreshnessPolicy.refreshPlan(new long[]{now-h,now-2*h}, now, false, true).isEmpty());
        System.out.println("ReportFixTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
