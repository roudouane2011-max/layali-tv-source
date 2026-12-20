package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** v1.17: session-start freeze fix â€” sync lock must not block UI thread. */
public class FreezeTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{return new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8);}catch(Exception e){return "";} }
    public static void main(String[] a){
        String sb=read("app/src/main/java/dev/layali/tv/SbSync.java");
        check("dedicated sync lock", sb.contains("SYNC_LOCK") && sb.contains("synchronized (SYNC_LOCK)"));
        check("sync not class-monitor", !sb.contains("synchronized boolean syncNowInternal"));
        check("session not class-monitor", !sb.contains("synchronized SbSession session()"));
        check("signedIn lock-free fast path", sb.contains("volatile SbSession cached") && sb.contains("volatile boolean loaded"));
        check("no SbSync.class monitor", !sb.contains("synchronized (SbSync.class)"));
        check("version 1.94/95", read("app/src/main/AndroidManifest.xml").contains("1.94"));
        System.out.println("FreezeTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}

