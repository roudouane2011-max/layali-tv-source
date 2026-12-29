package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
/** Language-mixing gate (owner 2026-12-16): no hardcoded Arabic UI strings
 *  outside the allowlisted matching/dictionary/identity files, ar/en key
 *  parity, and the common provider-category dictionary. */
public class LanguageTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(Path p){ try{ String s=new String(Files.readAllBytes(p),StandardCharsets.UTF_8); String nm=p.getFileName().toString(); for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(nm.equals(b+".java")){ for(int i=1;i<=4;i++){ Path q=p.resolveSibling(b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);} } } return s;}catch(Exception e){return "";} }
    public static void main(String[] a) throws Exception {
        // 1) Hardcoded Arabic literals gate. Allowlist: category matching keys,
        //    splash bilingual identity, dictionary keys (in policy file).
        Set<String> allow = new HashSet<>(Arrays.asList(
            "CategoryOrderPolicy.java", "SplashView.java", "MatchPolicy.java")); // MatchPolicy = team/league name dictionary
        Path pkg = Paths.get("app/src/main/java/dev/layali/tv");
        List<String> offenders = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(pkg, "*.java")) {
            for (Path p : ds) {
                if (allow.contains(p.getFileName().toString())) continue;
                String s = read(p).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", ""); // comments are not UI strings
                Matcher m = Pattern.compile("\"([^\"\\\\]*(?:\\\\.[^\"\\\\]*)*)\"").matcher(s);
                while (m.find()) {
                    String lit = m.group(1);
                    for (int i = 0; i < lit.length(); i++) {
                        char ch = lit.charAt(i);
                        if (ch >= '\u0600' && ch <= '\u06FF') { offenders.add(p.getFileName()+": "+lit); break; }
                    }
                }
            }
        }
        check("no hardcoded Arabic UI strings " + offenders, offenders.isEmpty());
        String acct = read(pkg.resolve("AccountActivity.java"));
        check("account uses i18n", acct.contains("R.string.acct_title") && acct.contains("R.string.acct_who")
                && acct.contains("LAYOUT_DIRECTION_LOCALE") && !acct.contains("LAYOUT_DIRECTION_RTL"));

        // 2) ar/en key parity.
        Set<String> en = keys(read(Paths.get("app/src/main/res/values/strings.xml")));
        Set<String> ar = keys(read(Paths.get("app/src/main/res/values-ar/strings.xml")));
        check("strings parity en=" + en.size() + " ar=" + ar.size(), en.equals(ar));
        check("account keys present", en.contains("acct_title") && en.contains("cat_quran")
                && en.contains("free_tv_name") && en.contains("profile_default_n"));

        // 3) Category dictionary: generic translated, original fallback kept.
        check("dict quran", "cat_quran".equals(CategoryOrderPolicy.labelKey("Quran"))
                && "cat_quran".equals(CategoryOrderPolicy.labelKey("القرآن الكريم")));
        check("dict nature", "cat_nature".equals(CategoryOrderPolicy.labelKey("Nature"))
                && "cat_nature".equals(CategoryOrderPolicy.labelKey("الطبيعة والمناظر")));
        check("dict bein", "cat_bein_sports".equals(CategoryOrderPolicy.labelKey("beIN SPORTS"))
                && "cat_bein_ent".equals(CategoryOrderPolicy.labelKey("beIN Entertainment")));
        check("dict arab/algeria", "cat_arab".equals(CategoryOrderPolicy.labelKey("Arabic"))
                && "cat_algeria".equals(CategoryOrderPolicy.labelKey("Algeria")));
        check("dict common", "cat_kids".equals(CategoryOrderPolicy.labelKey("Kids"))
                && "cat_movies".equals(CategoryOrderPolicy.labelKey("Movies 4K"))
                && "cat_news".equals(CategoryOrderPolicy.labelKey("أخبار")));
        check("dict fallback original", CategoryOrderPolicy.labelKey("France") == null
                && CategoryOrderPolicy.labelKey("OSN Yahala") == null
                && CategoryOrderPolicy.labelKey("beIN Sports 1") == null);
        String live = read(pkg.resolve("LiveActivity.java"));
        String home = read(pkg.resolve("HomeActivity.java"));
        String browse = read(pkg.resolve("BrowseActivity.java"));
        check("chips display dictionary, key original",
                live.contains("CategoryLabels.display(this, g), g")
                && home.contains("CategoryLabels.display(this, g), g")
                && browse.contains("CategoryLabels.display(BrowseActivity.this, groups.get(i)), groups.get(i)"));
        String free = read(pkg.resolve("FreeCatalog.java"));
        check("free names display-mapped, ids stable",
                read(pkg.resolve("CategoryLabels.java")).contains("freeName") && free.contains("TV_LABEL = \"Free catalogue\""));
        // 4) Instant switch + cross-device sync hooks (owner 2026-12-16).
        String base = read(pkg.resolve("LayaliActivity.java"));
        check("instant switch recreates on resume, no restart",
                base.contains("maybeRecreateForLanguage") && base.contains("recreate()")
                && base.contains("recreateResumedForLanguage"));
        check("player never interrupted by language flip",
                read(pkg.resolve("PlayerActivity.java"))
                    .contains("recreateOnLanguageChange() { return false; }"));
        String sync = read(pkg.resolve("SbSync.java"));
        check("language rides profile blob LWW",
                sync.contains("payload.put(\"applang\"")
                && sync.contains("applang_at")
                && sync.contains("putSettingRemote(\"applang\"")
                && sync.contains("recreateResumedForLanguage"));
        check("settings change pushes sync",
                read(pkg.resolve("SettingsActivity.java")).contains("SbSync.noteLocalChange()"));
        // 5) OWNER RULE: Western digits 123 always, Arabic and English.
        String appLocale = read(pkg.resolve("AppLocale.java"));
        check("western digits forced nu-latn",
                appLocale.contains("nu-latn") && appLocale.contains("localeFor"));
        // No Arabic-Indic digits in any string resource (UI text).
        String arStrings = read(Paths.get("app/src/main/res/values-ar/strings.xml"));
        String enStrings = read(Paths.get("app/src/main/res/values/strings.xml"));
        boolean indic = false;
        for (String s : new String[]{arStrings, enStrings})
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if ((ch >= '\u0660' && ch <= '\u0669')
                        || (ch >= '\u06F0' && ch <= '\u06F9')) indic = true;
            }
        check("no arabic-indic digits in strings", !indic);
        System.out.println("LanguageTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
    static Set<String> keys(String xml){
        Set<String> out = new HashSet<>();
        Matcher m = Pattern.compile("<string name=\"([^\"]+)\"").matcher(xml);
        while (m.find()) out.add(m.group(1));
        return out;
    }
}
