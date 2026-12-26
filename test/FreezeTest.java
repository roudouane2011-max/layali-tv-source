package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** v1.17: session-start freeze fix â€” sync lock must not block UI thread. */
public class FreezeTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{ String s=new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8); return s+layers(rel); }catch(Exception e){return "";} }
    static String layers(String rel){ String s=""; for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(rel.endsWith("/"+b+".java")||rel.endsWith("\\"+b+".java")||rel.equals(b+".java")){ String base=rel.substring(0,rel.length()-(b+".java").length()); for(int i=1;i<=4;i++){ try{ java.nio.file.Path q=Paths.get(base+b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);}catch(Exception e){} } } } return s; }
    public static void main(String[] a){
        String sb=read("app/src/main/java/dev/layali/tv/SbSync.java");
        check("dedicated sync lock", sb.contains("SYNC_LOCK") && sb.contains("synchronized (SYNC_LOCK)"));
        check("sync not class-monitor", !sb.contains("synchronized boolean syncNowInternal"));
        check("session not class-monitor", !sb.contains("synchronized SbSession session()"));
        check("signedIn lock-free fast path", sb.contains("volatile SbSession cached") && sb.contains("volatile boolean loaded"));
        check("no SbSync.class monitor", !sb.contains("synchronized (SbSync.class)"));
        check("version 1.136/137", read("version.properties").contains("versionName=1.136"));
        String store=read("app/src/main/java/dev/layali/tv/StoreSources.java");
        check("sources cache fingerprint", store.contains("cachedSourcesKey") && store.contains("copySources(cachedSources)"));
        check("sources cache invalidated", store.contains("invalidateSourcesCache();"));
        String caps=read("app/src/main/java/dev/layali/tv/PlatformCapabilities.java");
        check("capabilities model", caps.contains("posterWhileEnriching") && caps.contains("heroCollapsesOnProven"));
        check("home uses capabilities", !read("app/src/main/java/dev/layali/tv/HomeActivity.java").contains("UiAdaptive.isTV"));
        String base=read("app/src/main/java/dev/layali/tv/LayaliActivity.java");
        check("handler registry", base.contains("pendingDelayed") && base.contains("removeCallbacks"));
        String guard=read("app/src/main/java/dev/layali/tv/guard/Guard.java");
        check("catch policy ignored()", guard.contains("public static void ignored"));
        System.out.println("FreezeTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}

