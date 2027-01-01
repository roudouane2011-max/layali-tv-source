<div align="center">

<img src="app/src/main/res/drawable-nodpi/layali_crescent.png" width="120" alt="Layali TV logo" />

# Layali TV — ليالي TV

**مشغّل IPTV عربي أولًا لأندرويد TV والهاتف — تطبيق واحد، تجربتان، نواة مشتركة واحدة.**

واجهة تلفاز سينمائية بالريموت وواجهة هاتف باللمس، فوق نفس قاعدة البيانات
والمشغّل والحسابات والمصادر. يعمل على أجهزة TV الرخيصة بلا GMS كما يعمل
على الهاتف، بنفس الحزمة.

[![CI](https://github.com/roudouane2011-max/layali-tv-source/actions/workflows/ci.yml/badge.svg)](https://github.com/roudouane2011-max/layali-tv-source/actions/workflows/ci.yml)
![Version](https://img.shields.io/badge/version-1.155%20(156)-7800CE)
![minSdk](https://img.shields.io/badge/minSdk-24-3DDC84?logo=android&logoColor=white)
![targetSdk](https://img.shields.io/badge/targetSdk-34-3DDC84?logo=android&logoColor=white)
![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)
![Platform](https://img.shields.io/badge/Android%20TV%20%7C%20Phone-12071F)

[المزايا](#المزايا) · [لقطات](#لقطات) · [التثبيت](#التثبيت) ·
[البدء السريع](#البدء-السريع-إضافة-مصدر) · [الريموت](#التحكم-بالريموت) ·
[البناء](#البناء-من-المصدر) · [المعمارية](#المعمارية) ·
[الحالة](#حالة-المشروع-بصراحة) · [المساهمة](#المساهمة)

</div>

> [!IMPORTANT]
> **لا يأتي التطبيق بأي قنوات أو أفلام أو اشتراكات.** Layali TV مشغّل فقط:
> كل المحتوى يأتي من مصدر يضيفه المستخدم بنفسه (قائمة M3U، حساب
> Xtream-Codes، بوابة Stalker، أو إضافة Stremio). مسؤولية المحتوى وحقوقه
> على المستخدم ومزوّده.

> [!NOTE]
> **English summary:** Layali TV is an Arabic-first (full RTL) IPTV player
> for Android TV and phones — one APK, a cinematic remote-first TV UI and a
> touch-first phone UI over a single shared core. It ships with **no
> content**: users bring their own M3U / Xtream / Stalker / Stremio sources.
> Current build: **v1.155 (156)** in progress (thin client /v1: when signed in and the owner's home catalogue server answers capabilities thin:true, the TV loads package/browse/search pages from PostgreSQL instead of downloading/parsing every playlist locally; lists carry no provider URLs, /v1/play resolves inside the player, 456 refusals report centrally; any failure falls back to the local catalogue unchanged; torrent direct flavour only, Play clean; no Google upload until all errors end); minSdk 24, Java 17, Media3/ExoPlayer,
> local SQLite catalogue with paged reads, fail-closed test gate in CI.

---

## لقطات

| البث المباشر — معاينة «الآن/التالي» | الإعدادات — شبكة ريموت |
|:---:|:---:|
| ![Live TV](docs/screenshots/live-tv.jpg) | ![Settings](docs/screenshots/settings-tv.jpg) |
| **الحساب والمزامنة والملفات الشخصية** | |
| ![Account](docs/screenshots/account-tv.jpg) | |

<sub>لقطات حقيقية من تلفاز المالك على v1.117. أسماء القنوات والفئات الظاهرة
من مصادر المالك نفسه، وليست محتوى مدمجًا في التطبيق.</sub>

## الهوية

بنفسجي VIP سينمائي `#12071F` / `#7800CE` وحلقة تركيز ذهبية
`#F5B841` بلا توهّج، باعتماد المالك 2026-12-30. كل الألوان الصلبة
في `DesignTokens` وحده. أيقونات
عائمة رمزية، خط Almarai، أرقام غربية (123456789) دائمًا، عربي/إنجليزي
فقط، وRTL كامل من الجذر.

## المزايا

### المصادر والكتالوج

- **مصادر متعدّدة في كتالوج واحد** — M3U / Xtream-Codes / Stalker (MAC) /
  Stremio، مع دمج موحّد (`unified_key`) وإزالة تكرار وتقييم صحة لكل مصدر.
- **كتالوج SQLite محلي** بهجرة إضافية آمنة، يُقرأ **صفحات** عند التمرير
  بدل بنائه كاملًا في الذاكرة؛ التحديث تزايدي، والمزامنة مهدّأة (عند تغيير
  فعلي وبفاصل أدنى).
- **استيراد ملفات مصادر** (`.txt` / `.m3u`): روابط مباشرة، `name|url`،
  `#EXTINF`، قوائم حسابات (`host:` / `Username:` / `Password:` بعناوين
  إنجليزية أو فرنسية أو عربية)، سطر `host user pass`، روابط Xtream، بوابة
  Stalker مع `MAC:` — مع فحص خفيف وتصنيف كل مصدر قبل الإضافة، ولصق من
  الحافظة أو جلب من رابط http(s).
- **تنبيه انتهاء الاشتراك** — فحص يومي خفيف وإشعار واحد عند اقتراب
  الانتهاء (3 أيام) أو بعده.
- **بحث في الكتالوج الكامل** في SQLite وXtream VOD/مسلسلات، لا في الجزء
  المقيم في الذاكرة وحده.

### واجهة التلفاز

- **رئيسية سينمائية**: شريط علوي نصي، Hero يغطّي الشاشة كاملة ويدور
  حتى مع التركيز عليه، ثم مباريات مهمة وصف «ترند الآن» ثم «أكمل
  المشاهدة» (أفلام/مسلسلات من مصادر المستخدم نفسه)
  (الضغط يفتح التفاصيل) — بلا أخبار خارجية. كل الصفوف الحاضرة
  مكدّسة تحت Hero والنزول يمرّ بها مع لمحة من الصف التالي.
- **أفلام/مسلسلات عائمة**: البوسترات تطفو فوق مشهد Hero بتدرّج قراءة
  سفلي، بلا منطقة محتوى سوداء معتمة.
- **تنقّل D-pad حتمي** مدقّق بكل مراحله: النزول لا ينحرف في الصف الأخير
  الناقص، Down ثم Right يبقى في الصف، لوحات المشغّل محبوسة التركيز وBACK
  يغلق اللوحة قبل المشغّل ويعيد التركيز لفاتحها. RTL/LTR صحيحان — لا
  ينعكس الريموت مع تغيير اللغة.
- **صفحة بث بمعاينة حية**: فئات وقائمة قنوات مرقّمة ومعاينة كبيرة
  بـ«الآن/التالي» من دليل البرامج (XMLTV).
- **مباريات في Hero** بقنوات مذيعين مطابقة من مصادر المستخدم نفسه فقط،
  و«لا قناة مطابقة» صريحة عند غيابها — لا قنوات مخترعة.

### واجهة الهاتف

ليست تصغيرًا لواجهة التلفاز: تنقّل سفلي من خمسة أقسام (**الرئيسية، البث،
أفلام، مسلسلات، حسابي**) وحسابي خامسًا هو دائرة الحالة نفسها بحلقة حالة
المصادر (خضراء/حمراء/كهرمانية)، والإعدادات والمصادر والمزامنة داخلها.
Hero مدمج ثم أكمل المشاهدة ثم مباريات ثم ترند. بث بمعاينة ثابتة: لمسة
قناة مختلفة تبدّل المعاينة فورًا، ولمسة المختارة تشغّل. أفلام/مسلسلات
بشبكة ملصقات وتفاصيل وحلقات، ومشغّل لمس بورقات صوت/ترجمة/جودة.

### المشغّل

- **Media3/ExoPlayer داخلي** — تبديل قنوات سريع، ترجمات OpenSubtitles،
  اختيار جودة، مؤقّت نوم، إدخال رقم القناة من الريموت، قائمة قنوات داخل
  المشغّل (الكل/المفضلة + فئات + «الآن/التالي»)، وزر القناة السابقة.
- **سيرفر تشغيل تلقائي الأفضل** بمصدر نشط واحد مع بديل يدوي من إعدادات
  المشغّل؛ الاختيار اليدوي يغلب دائمًا.
- **تبديل تلقائي للمصدر عند فشل البث** إلى نسخة أخرى من نفس القناة
  الموحّدة، مرتّبة بتقييم صحة مقيس، وحدّ الاتصال (456/429) ينتقل لمصدر
  آخر فقط.
- **استرداد ذكي من التجمد**: كشف تجمد الصورة ثم سلّم تخفيض جودة ← إعادة
  اتصال ← نسخة مصدر أخرى ← رسالة خطأ عربية واحدة صادقة.
- **HEVC/4K بحدود العتاد الحقيقية**: تفضيل HEVC ثم AVC (وAVC أولًا
  بعد فشل مفكّك HEVC) وسماح حتى
  3840x2160@60 أينما يدعمه مفكّك الجهاز؛ جهاز بلا مفكّك عتادي لا يكتسبه
  بالبرنامج، وعندها استرداد مرحلي (مفكّك بديل ومنه البرمجي، سقف 1080p).
- تقدّم «أكمل المشاهدة» لا يُمحى بكتابة صفرية عند التوقف أو الخطأ.
- زر «الإعلان» من رابط المزوّد فقط، **مطفأ افتراضيًا** ولا يظهر إلا بعد
  تشغيل «إعلانات المزود» من الإعدادات.

### الحساب والأمان

- **ملفات شخصية + PIN**: 5 محاولات ثم قفل متضاعف، ملف أطفال يقيّد
  الإعدادات والمصادر، وقفل قنوات وفئات لكل ملف.
- **تذكير ببرامج الدليل** قبل بدايتها 5 دقائق، يعيد جدولته بعد الإقلاع.
- **مزامنة اختيارية** للمفضلة والتقدّم والإعدادات عبر Supabase، مع اقتران
  تلفاز↔هاتف برمز 6 أرقام. تشفير E2E (`l2:`) مكتمل في الكود ومختبَر
  بمسار جهازين، لكنه **مطفأ افتراضيًا** حتى يُفعَّل صراحة من صفحة الحساب
  برمز استرجاع — حتى ذلك الحين المزامنة `l1:` وليست E2E.
  التفاصيل: [`docs/SYNC-E2E.md`](docs/SYNC-E2E.md).
- **حارس تشخيص** يحوّل التجمّد والانقطاع إلى سبب مقروء، مع تنقية كل
  بيانات الاعتماد قبل أي سجل أو تصدير.
- **تحديث داخل التطبيق** عبر HTTPS فقط، مع تحقّق sha256 وشهادة التوقيع
  قبل تسليم الـ APK لمثبّت النظام. المفاتيح لا تدخل الـ APK أبدًا.

## التثبيت

> [!WARNING]
> **لا يوجد إصدار عام منشور بعد** — لا صفحة Releases ولا متجر. الخياران
> الحاليان: بناء الـ APK من المصدر (أدناه)، أو APK موقّع من المالك
> مباشرة. أي موقع آخر يعرض «Layali TV» للتحميل ليس منا.

### على التلفاز (Android TV / TV Box)

1. انسخ الـ APK إلى ذاكرة USB أو نزّله بمتصفح التلفاز.
2. فعّل «التثبيت من مصادر غير معروفة» لتطبيق الملفات الذي ستفتح منه.
3. افتح الـ APK وثبّته. الترقية فوق نسخة سابقة تحفظ البيانات
   (`adb install -r` أو فتح الـ APK الأحدث مباشرة).

عبر ADB من الحاسوب:

```bash
adb connect <TV-IP>:5555
adb install -r layali-tv-v1.144.apk
```

### على الهاتف

نفس الـ APK تمامًا — التطبيق يكشف الجهاز بقدرات المنصة ويعرض واجهة
الهاتف تلقائيًا. افتح الملف واسمح بالتثبيت من مصدره عند الطلب.

**المتطلبات:** Android 7.0 (API 24) فأحدث، تلفاز أو هاتف. لا يحتاج GMS.

## البدء السريع: إضافة مصدر

1. افتح **حسابي ← المصادر** (على التلفاز من الشريط العلوي).
2. اختر نوع المصدر: **M3U** (رابط قائمة)، **Xtream** (خادم + اسم مستخدم
   + كلمة سر)، **Stalker** (بوابة + MAC)، أو **استيراد ملف** لقائمة
   حسابات جاهزة.
3. انتظر فهرسة الكتالوج الأولى — على مصادر كبيرة قد تأخذ وقتًا؛ بعدها
   القراءة صفحات فورية والتحديث تزايدي.
4. ابدأ من **البث المباشر** أو **الأفلام/المسلسلات**، والبحث يغطي
   الكتالوج كاملًا.

> بيانات مصدرك تبقى على جهازك؛ لا تُرسل إلا إلى خادم مصدرك نفسه،
> وتُنقّى من كل سجل وتشخيص.

## التحكم بالريموت

| الزر | الفعل |
|---|---|
| الأسهم | تنقّل حتمي بين الصفوف والعناصر — بلا قفزات عشوائية |
| OK | تشغيل / فتح / تأكيد |
| BACK | إغلاق اللوحة المفتوحة أولًا، ثم رجوع طبقي |
| أرقام | قفزة مباشرة لرقم القناة داخل المشغّل |
| CH +/− | القناة التالية/السابقة |
| PLAY/PAUSE | إيقاف واستئناف (ضغطة واحدة محروسة من التكرار) |

## المعمارية

```mermaid
flowchart TD
    subgraph UI["طبقتا عرض — هوية واحدة"]
        TV["واجهة تلفاز<br/>ريموت · Hero كامل"]
        PH["واجهة هاتف<br/>لمس · تنقّل سفلي"]
    end
    subgraph CORE["نواة مشتركة واحدة"]
        CAT["Catalog<br/>SQLite · صفحات · صحة مصادر"]
        PLY["Player<br/>Media3 · استرداد · بدائل"]
        STO["Store<br/>ملفات · مفضلة · تقدّم · إعدادات"]
        SYN["Sync<br/>Supabase · اقتران · E2E اختياري"]
    end
    SRC["مصادر المستخدم<br/>M3U · Xtream · Stalker · Stremio"]
    TV --> CORE
    PH --> CORE
    SRC --> CAT
```

- Java Views في كل الشاشات، وCompose في صفحة الإعدادات (إثبات هجرة
  تدريجية صفحة صفحة فوق النواة المستقرة).
- نظام تصميم واحد داخل التطبيق (`design/DesignTokens.java`) تطبّقه كل
  الصفحات؛ الخادم للنصوص والسياسات فقط.
- سياسات نقية مختبَرة على JVM لكل قرار تنقّل/تشغيل/استرداد، والهوية
  (`versionCode`/`versionName`) في `version.properties` وحده.

تفاصيل أعمق: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) ·
[`docs/PRIVACY.md`](docs/PRIVACY.md) ·
[`docs/TV-NAV-UX-REPORT-AR.md`](docs/TV-NAV-UX-REPORT-AR.md)

## البناء من المصدر

Gradle هو خط الشحن الرسمي الوحيد؛ R8 مفعّل افتراضيًا بسياسة محافظة
(بلا تشويش/تحسين) مع رجوع موثّق.

```bash
# المتطلبات: JDK 17 + Android SDK 36 + build-tools 36.0.0
git clone https://github.com/roudouane2011-max/layali-tv-source.git
cd layali-tv-source
./gradlew :app:assembleDirectDebug      # بناء تطوير
./gradlew :app:assembleDirectRelease    # APK جانبي (موقّع إن وُجد المفتاح)
./gradlew :app:bundlePlayRelease        # AAB لمتجر Play
```

> **مهم (تصحيح مراجعة 2026-12-28):** المستودع له نكهتان منذ v1.108
> (`direct` و`play`)، فلم تعد المهام بلا اسم نكهة (`assembleDebug`،
> `assembleRelease`، `lintDebug`) موجودة — كانت الأوامر المذكورة هنا لا تُنفَّذ.
> كل مهمة تحمل اسم النكهة، وهو ما يستخدمه CI نفسه. التفاصيل:
> [`docs/BUILD.md`](docs/BUILD.md).

`assembleRelease` يُوقَّع تلقائيًا فقط حيث يوجد مفتاح المالك **خارج
الشجرة** (`../layali-keys/` أو `LAYALI_KS_FILE` مع كلمتي السر)؛ بدونه
يبقى الناتج غير موقّع ولا يفشل البناء — هكذا يبني CI. مفتاح التوقيع لا
يدخل المستودع ولا CI أبدًا.
التفاصيل: [`docs/BUILD.md`](docs/BUILD.md) ·
[`docs/GRADLE-EQUIVALENCE.md`](docs/GRADLE-EQUIVALENCE.md).

## الاختبارات والبوابة

بوابة **fail-closed** داخل خط البناء قبل التغليف: مجموعات Java نقية،
هوية بلا بنفسجي، أرقام غربية، RTL، مصدر إصدار واحد، جرد شاشات كامل (كل
Activity **وكل receiver/service محلي** معلن في المانيفست له صنف)، تصاعد
`versionCode`، اكتمال DDL لكل سطح Supabase، صدق نكهة Play، وثبات مفتاح
الامتثال — أي خرق يفشل البناء.

CI على GitHub يشغّل مع كل دفع: (1) المجموعات النقية + البوابة بلا Android
SDK؛ (2) بناء Gradle للنكهتين مع اختبارات JUnit/Robolectric وlint + بوابة
lint تفشل على أخطاء `NewApi`/`MissingPermission`، و`assembleDirectRelease`
و`bundlePlayRelease` غير موقّعين. المهمتان مربوطتان بـ `concurrency`
وبسقف زمني.

```bash
tools/run-tests.sh                        # Linux/macOS/CI — بلا Android SDK
./run_tests.ps1                           # Windows
./gradlew :app:testDirectDebugUnitTest    # اختبارات JUnit للسياسات
./gradlew :app:layaliGate                 # البوابة كاملة داخل Gradle
```

> **ما لم يُشغَّل على هذا الفرع (مراجعة 2026-12-28):** صندوق المراجعة لا يحتوي
> JDK ولا وصولًا إلى Maven، لذلك **لم تُنفَّذ أي مجموعة ولا أي بناء هنا**.
> كل ما هو مثبت في هذا الفرع: `bash -n` على البوابة، وإعادة تنفيذ الفحوص
> 6/7/8/9/10 يدويًا على شجرة الملفات، ومطابقة القوائم، ثم إعادة تشغيل البوابة
> كاملة بعد إصلاح واجهة البث (94 صنفًا / 69 مجموعة / 69 ملف اختبار — عدًّا آليًا). الأعداد تُقرأ من مخرَج `tools/run-tests.sh`
> عند أول تشغيل حقيقي، لا تُنسَخ من هنا.

البوابة أربع عشرة فحصًا fail-closed (كانت ستة)، منها أربعة جديدة بعد مراجعة
2026-12-28 للتدقيق: تصاعد `versionCode`، وأن كل جدول/RPC يستدعيه التطبيق له DDL
في [`supabase/`](supabase/)، وصدق نكهة Play (لا كتالوج جاهز، لا بريسيت
مُعلَّبة، لا إذن تثبيت)، وأن `Distribution.PLAY` ثابت ترجمة لا قراءة
انعكاسية تفشل «مفتوحة». ومن مراجعة واجهة البث في نفس اليوم ثلاثة أخرى:
أن لا يُنسَّق وقت بـ `Locale.getDefault()` (يُخرج أرقامًا هندية شرقية على جهاز
عربي ولا يراه فحص «الأرقام الغربية» لأنه يقرأ النص لا التشغيل)، وألا يُعاد
كتابة لون له رمز في `DesignTokens` خارج `design/`، وألا تُكرَّر قاعدة أعمدة
الشبكات خارج `GridColumnsPolicy` ولا يُمرَّر عدد أعمدة حرفيًا إلى
`GridLayoutManager`.

## سجل التعديلات (المساعد Claude)

> كل تعديل يُسجَّل هنا فور إجرائه. الحالة: **في هذا الباتش** = موجود في الكود الآن.
> تُحدَّث الحالة بعد البناء والتحقق على جهاز المالك.

### 2027-01-01 — v1.155 (156): ربط التلفاز بالعقد الرفيع /v1
- `ThinClient` probes `/v1/capabilities` (home LAN first, Tailscale second, Supabase Bearer); thin:true loads package hero/rows + first browse page per kind as the resident set and skips local playlist download/parse entirely. Browse category/search and Live beIN shelves fetch server pages and union them in. Thin records carry `thin://<workId>` only — no provider URL in any list; the player resolves via `/v1/play`, strict alternatives via `/v1/item`, and provider refusals (456) post to `/v1/play/report` for a central cooldown. Server failure = local catalogue path unchanged.

### 2027-01-01 — v1.154 (155): إصلاح ميداني — ترجمة تقتل الفيلم + سيرفرات اثنين + رفوف beIN
- External subtitles are parsed into Media3 cues (`ProgressiveMediaSource` + `SubtitleExtractor`) instead of raw SRT fed to the text renderer (field: 25 playback errors, film looped every few seconds); a subtitle fault is now a text-track layer only, never a server switch.
- Movies/Series merge EVERY enabled Xtream(-derived) source (deduped by panel account, capped, per-source counts logged); each copy carries its source label/prefix/tagged id, info/episodes resolve to their own source; M3U catalogue-DB rows join browse; alternatives include Xtream copies and log offered/excluded counts with reasons.
- Catalogue DB alternative queries diversify one row per (source,url); `source_meta` backfills from stored rows so all sources are counted.
- beIN shelves count channels with no category, recognise BEINSPORTS/Arabic name variants, and log shelf counts, clicks and filter results.
- Scheduled/auto sync defers during playback; an in-round history merge no longer re-arms the sync loop.
- No Google upload until all errors end (owner order).

### 2027-01-01 — v1.153 (154): استدعاء كل المصادر + قسم beIN
- Playback alternatives invoke every enabled source: exact key + tvg-id rows + bounded name-token candidates verified by `IdentityPolicy` (kind/year/episode guards), so copies renamed by language/country/year/tag order are no longer hidden.
- Stremio addons (no catalogue) are listed in the playback-server menu for movies/series and resolved by IMDb identity via the owner's proxy.
- Live: dedicated beIN element — beIN Sports 4K, then HD, then SD, then beIN Entertainment below them (virtual shelves over all sources).

### 2027-01-01 — v1.152 (153): بروكسي ترجمة على خادم المالك
- New `layali-subs-proxy` on the owner's server (`api.elgoleadevl.com/layali/subs`): SubDL key (when set) lives only in the server env; keyless OpenSubtitles-v3 upstream resolved title→TMDB→IMDb server-side; Arabic-first merge; files stream through the proxy so no key reaches the device.
- TMDB proxy gained `/layali/tmdb/external` (imdb_id only).
- Settings: subtitle source order adjustable — proxy first (default) / my keys first / proxy only / proxy off. BYO OpenSubtitles/SubDL keys still work.
- No Google upload until all errors end (owner order).

### 2027-01-01 — v1.151 (152): خطة تصليح سيرفرات التشغيل
- Playback-server list merges resident copies with full DB rows (cap 24, DB cap 64), each row named with its measured state.
- A second error while the switch-ask dialog is open can no longer bypass the owner's answer; error box and server panel never stack.
- ExoPlayer internal retries stop on 401/403/429/456/458/509.
- A source failing 3+ times is never shown as connected.
- No Google upload until all errors end (owner order).

### 2027-01-01 — v1.150 (151): مدير موارد برو
- Connection lease per ACCOUNT (host + hashed username, no credential stored): on HTTP 456 a copy from the same account is never tried, circuit breaker 60 s then 5 min with visible countdown, ask-before-switch kept.
- Catalog single-flight: duplicate entries of the same account (M3U + derived Xtream) download once per refresh.
- Image negative cache: 400/404/410 learned 7 days, 403 one day, 429 pauses the whole host one hour.
- Subtitle broker honesty: "no Arabic, attached files listed" stated instead of silent substitution.
- No Google upload until all errors end (owner order).

### 2027-01-01 — v1.149 (150): تورنت مباشرة فقط + سيرفرات تشغيل
- Torrent (infoHash) Stremio streams play in the direct flavour via a local libtorrent engine serving 127.0.0.1 HTTP with Range; Play flavour carries a stub only, no torrent code or native library.
- Playback servers: auto-best by default, server list on demand in the player, ask before switching on failure, manual choice remembered by source label.

### 2027-01-01 — v1.148 (149): اختبار Stremio صادق

- اختبار مصدر Stremio لم يعد يقول «متصل» لمجرد رد المانيفست: إضافة بلا كتالوج (بث فقط) تحذّر صراحة أنها لا تضيف محتوى وتحتاج رابطًا مُهيّأً، و`configurationRequired` بلا مقطع إعداد تحذّر كذلك (`StremioPolicy` نقية مختبرة).
- الرابط المُهيّأ يُحفظ كاملًا بمقطع الإعداد، ويُقبل بصيغة `stremio://…/manifest.json` أيضًا.
- فشل حلّ البث يُشرح بالعربية (لا بث / تورنت فقط) بدل الرموز الخام.
- بلا رفع Google حتى تنتهي كل الأخطاء (أمر المالك).

### 2026-12-31 — v1.147 (148): إدارة المصادر

- نوع السيرفر قائمة منسدلة يهبط عليها الريموت؛ ⋮ قابلة للاختيار والضغطة الطويلة تفتح الأفعال (حذف/تعديل/نقل).
- تنبيه عند فشل مصدر 3 مرات متتالية مع تأكيد قبل الحذف، وحذف متعدد للمصادر الميتة/الفاشلة/المنتهية مع تراجع.
- بلا رفع Google حتى تنتهي كل الأخطاء (أمر المالك).

### 2026-12-31 — v1.146 (147): خمسة إصلاحات ميدانية
| التعديل | الملف | الحالة |
|---|---|---|
| هبوط تركيز موحّد متحقق بعد التخطيط (أفلام/مسلسلات/بث)، أيقونات مشغّل باتجاه ثابت LTR، ترجمة عربية أولًا وكل الملفات للاختيار، إخفاء فئات فارغة، وصف Hero داخل الإطار | `BrowseActivity.java`، `LiveActivity.java`، `PlayerActivity.java`، `SubsHub.java`، `CinematicHeroView.java` | بوابة 71/71؛ بناء/تثبيت بانتظار؛ لا رفع Google بأمر المالك |

### 2026-12-31 — v1.145 (146): شريط علوي نصي وفحص صحة القنوات المرئية

| التعديل | الملف | الحالة |
|---|---|---|
| إلغاء الشريط الجانبي الزجاجي للتلفاز: شريط علوي نصي كامل العرض بلا أيقونات أقسام (بحث + R باقيان)، Hero يدور على التلفاز حتى مع التركيز، سلّم Home: مباريات ← ترند ← أكمل | `AppNav.java`، `NavPolicy.java`، `HeroCarousel.java`، `HomeRowPolicy.java` | بوابة 71/71 وCI أخضر؛ بناء موقّع مثبّت على تلفاز المالك والبيانات محفوظة؛ لقطات/حكم ريموت ومانيفست 146 ورفع المغلق بانتظار |
| Live بلا زوم (بطاقات/رقائق/R: لون + حدّ ذهبي داخلي) وفحص صحة القنوات المرئية (خيطان، مضيف واحد، Range صغير، ميت فقط بعد فشلين حاسمين/3 مهلات، 403/429/456 لا تُميت، حارس كارثة >50%) | `LiveActivity.java`، `Theme.java`، `LiveProbePolicy.java` + `ChannelHealthProbe.java` (جديدان) | بوابة 71/71 وCI أخضر؛ بناء موقّع مثبّت على تلفاز المالك والبيانات محفوظة؛ لقطات/حكم ريموت ومانيفست 146 ورفع المغلق بانتظار |
| فشل كودك HEVC يفضّل AVC: بعد مرحلة مفكّك 2، وترتيب بدائل AVC ← مجهول ← HEVC | `PlayerActivityLayer3.java`، `FallbackPolicy.java`، `StreamErrors.java` | بوابة 71/71 وCI أخضر؛ بناء موقّع مثبّت على تلفاز المالك والبيانات محفوظة؛ لقطات/حكم ريموت ومانيفست 146 ورفع المغلق بانتظار |

### 2026-12-30 — v1.144 (145): نسخة طبق نموذج Stitch VIP

| التعديل | الملف | الحالة |
|---|---|---|
| شريط جانبي زجاجي أيمن للتلفاز (أيقونة+اسم)، شريط سفلي زجاجي للهاتف، خلفية بنفسجية متدرجة، بطاقات/أزرار زجاجية، توهّج بنفسجي عند التركيز — بأمر المالك صراحة خلاف قواعد «لا شريط/لا توهّج» السابقة | `AppNav.java`، `Theme.java`، `design/DesignTokens.java`، `NavPolicy.java` | بوابة 14/14 وCI أخضر؛ بناء موقّع وتثبيت تلفاز 2026-12-31 والبيانات محفوظة، مانيفست فرض 145 منشور؛ لقطات المقارنة ورفع المغلق بانتظار |

### 2026-12-30 — v1.143 (144): كل تعديلات وثيقة القرار في بناء واحد

| التعديل | الملف | الحالة |
|---|---|---|
| صفوف Home مكدّسة تحت Hero كامل الشاشة بلا إخفاء، لمحة صف تالٍ، Hero هاتف 62% | `HomeActivityLayer2.java`، `phone/PhonePolicy.java` | في هذا الباتش |
| WAL pragmas وفهرس فئات وعدّادات DB موحدة، EPG شرطي ETag، جودة ثابتة فوق ABR | `CatalogDb.java`، `CatalogEpg.java`، `PlayerActivityLayer1.java` | في هذا الباتش |
| مفضلة مسلسل، مسح سجل بحث، بحث صوتي بلغة الواجهة، دليل PageUp/Down وسقف ظاهر | `SeriesDetailActivity.java`، `SearchActivity.java`، `GuideActivity.java` | في هذا الباتش |

### 2026-12-30 — v1.142 (143): هوية بنفسجية VIP

| التعديل | الملف | الحالة |
|---|---|---|
| إرجاع كل الألوان الصلبة إلى `DesignTokens` وقلب الهوية بنفسجي VIP بلا توهّج، حلقة ذهبية للتركيز | `design/DesignTokens.java` + كل الشاشات | في هذا الباتش |

### 2026-12-30 — v1.141 (142): إخفاء الرابط المعروض في Live

| التعديل | الملف | الحالة |
|---|---|---|
| اسم المصدر الافتراضي كان الرابط الكامل فيظهر في شريط Live (وقد يحمل بيانات الدخول). الآن يُعرض host[:port] فقط، والهوية المخزّنة لا تتغير | `LiveCardPolicy.safeOrigin` (جديد)، `LiveActivity.java`، `test/LiveCardPolicyTest.java` (+4 حالات) | في هذا الباتش |

### 2026-12-30 — v1.141 (142): تركيز واضح وشعارات على لوحة داكنة

| التعديل | الملف | الحالة |
|---|---|---|
| تركيز بطاقات Live: حافة ذهبية رفيعة 2dp بحواف دائرية فوق التلوين الناعم. **ملاحظة:** كان التعليق يقول «بلا إطار» بقاعدة سابقة من المالك؛ هذا التعديل بطلب صريح بتاريخ 2026-12-30 ويتعارض معها عمداً | `LiveActivity.java` (`focusUnderline`) | في هذا الباتش |
| الشعارات المحتواة توضع على لوحة داكنة مدوّرة بدل الخلفية البيضاء الخام | `ChannelArt.java` (`applyArtScale`) | في هذا الباتش |

### 2026-12-29 — على الأساس v1.140 (هذا الباتش)

| التعديل | الملف | الحالة |
|---|---|---|
| مصدر HTTP واحد مشترك بـ OkHttp (اتصالات تُعاد استخدامها بين القنوات، وHTTP/2، وإعادة توجيه) للقنوات؛ `cleanHttp` للترجمات المحلية يبقى كما هو | `SharedHttp.java` (جديد)، `PlayerActivityLayer2/3.java`، `app/build.gradle` | في هذا الباتش |
| استخراج TS لبث IPTV: بدء على إطارات الاسترداد واكتشاف وحدات الوصول بلا AUD | `SharedHttp.mediaFactory` | في هذا الباتش |
| حكم الفشل `FailureVerdict` يسمّي طبقة الخطأ (شبكة، حدّ مزوّد، مفكّك، ...) ويصدّره في `VERDICT` | `guard/FailureVerdict.java` (جديد)، `guard/PlayerGuard.java`، `guard/Guard.java`، `guard/GuardInstaller.java` | في هذا الباتش |
| تصدير التشخيص إلى `layali-diag.txt` في نسخة release، وكشف تجمّد الواجهة بين 0.6 و2 ث | `guard/Guard.java`، `guard/GuardInstaller.java` | في هذا الباتش |
| WAL لقاعدة الكتالوج | `CatalogDb.java` | في هذا الباتش |
| الفئات المنقوطة تُعرض `Kids · Religious` بدل `Kids;Religious` | `CategoryLabels.java` | في هذا الباتش |
| تسجيل الصنف النقي والاختبار في البوابة | `test/sources.txt`، `test/suites.txt`، `test/FailureVerdictTest.java` | في هذا الباتش |

**أُلغي:** `forceEnableMediaCodecAsynchronousQueueing` (لا دليل على حاجته، ومفكّك الجهاز من نوع يُحذَّر منه).

## هيكل المشروع

```
version.properties                مصدر الهوية الوحيد (code 146 / 1.145)
app/build.gradle                  نكهتا direct + play، R8 مفعّل، layaliGate
app/src/main/java/dev/layali/tv/  النواة المشتركة + الواجهتان + الحارس،
  phone/PhonePolicy.java            وطبقات *Policy النقية (TelemetryConsent,
  design/DesignTokens.java          MemoryTrim, Nav, Trust, Perf, LiveCard,
                                    LiveGrid, GridColumns…), ومنها:
  guard/                          Guard · Redactor · EventLog · Watchdog · Level
app/src/direct/java/…             نسخة نكهة direct (PlotTranslator, MlKitInit)
app/src/play/java/…               نسخة نكهة play (المقابلان بلا ML Kit)
app/src/test/java/…               اختبارات Robolectric للنكهة المدمجة (أُضيفت
                                  ولم تُشغَّل هنا — راجع «ما لم يُشغَّل»)
app/src/main/res/                 strings (en + ar بتكافؤ كامل)، أيقونات، خطوط
app/proguard-rules.pro            قواعد R8 لخط Gradle
app/r8-manual.pro                 مطبَّقة في build.gradle — ليست يدوية فقط!
test/                             94 صنفًا نقيًّا + 69 مجموعة + sources/suites/excluded
tools/gate.sh                     بوابة fail-closed (14 فحصًا) قبل التغليف
tools/run-tests.sh                مشغّل المجموعات النقية (لا يحتاج Android SDK)
docs/                             BUILD · ARCHITECTURE · PRIVACY · SYNC-E2E ·
                                  GRADLE-EQUIVALENCE · TV-NAV-UX-REPORT-AR ·
                                  LIVE-UI-REPORT-AR (دراسة صفحة البث) · play/
supabase/                         3 ملفات SQL — مُعاد بناؤها من نداءات العميل،
                                  تُلصق فقط بعد مقارنتها بالمخطط الحي
libs/                             jars الخط اليدوي المتقاعد (لا يقرأها Gradle)
PROPRIETARY-NOTICE.md             بيان الملكية (لا يوجد LICENSE)
CONTRIBUTING.md · SECURITY.md     قواعد المساهمة · سياسة الإبلاغ
.github/                          CI · قوالب PR/Issue · CODEOWNERS · dependabot
build-win.sh · build-vm.sh        خط aapt2 اليدوي (متقاعد، خيار المالك فقط)
remote_gate.ps1                   بوابة الريموت على أجهزة المالك (لا تعمل في CI)
```

> **لا تُضِف «`libs/` غير مستخدم، فلنحذفه»** قبل قراءة
> [`libs/README.md`](libs/README.md): `build-win.sh` يحتاجه، وحذفه يسكت
> مسار المالك الاحتياطي.

## حالة المشروع بصراحة

**v1.145 (146)** — بناء موقّع مثبّت على تلفاز المالك والبيانات محفوظة، بوابة 71/71 وCI أخضر: شريط علوي
نصي للتلفاز بدل الشريط الجانبي، Hero دوّار مع التركيز، Live بلا زوم
مع فحص صحة القنوات المرئية، وتفضيل AVC بعد فشل HEVC.

**v1.144 (145)** — نسخة طبق نموذج Stitch بأمر المالك: شريط جانبي
زجاجي، توهّج بنفسجي، بطاقات زجاجية. بوابة 14/14 وCI أخضر.
بناء موقّع مثبّت على تلفاز المالك 2026-12-31 والبيانات محفوظة،
ومانيفست الفرض منشور بحد 145. غير مثبت بعد: لقطات مقارنة
بالنموذج (التلفاز في استعمال YouTube) وحكم المالك بالريموت،
ورفع AAB للاختبار المغلق.

**v1.140 (141)** — آلية فرض التحديث: مانيفست `layali-version.json`
يحمل `minVersionCode` و`force`؛ دون الحد حوار غير قابل للإغلاق
(لا «لاحقًا»، الرجوع محجوب) ويبقى الحجب دون اتصال من الحالة
المحفوظة. نسخة Play تفحص الحد وتفتح صفحة المتجر فقط، والمباشرة
تنزّل APK المتحقق منه (sha256 + شهادة). الفرض يسري على الإصدارات
الحاملة للآلية فصاعدًا. لا رفع Play في هذا البناء.

**v1.139 (140)** — إصلاح ربط التلفاز والمزامنة: صفّا حساب Google
والمزامنة على TV يفتحان شاشة الاقتران برمز بدل متصفح النظام الذي
كان يفشل بصمت (الهاتف يبقى دخول متصفح)، فشل المتصفح صار رسالة
صادقة، وبعد الاقتران مزامنة فورية بنتيجة مرئية (عدد المصادر أو
فشل صريح)، وصفحة الحساب تتجدد عند العودة مربوطًا. لا رفع Play
في هذا البناء؛ الإنتاج قرار المالك وحده.

**v1.138 (139)** — بناء خفيف واحد: Trending ببذرة محدودة مرة واحدة،
إلغاء جلب VOD/Series المسبق من الرئيسية، تصنيف تلفاز 2GB منخفضًا
(بوسترات نصف الحجم)، أنماط Regex ثابتة وعنوان منظّف مخزّن، تبديل
أفلام↔مسلسلات بلا إعادة إنشاء الشاشة، بحث بتغذية فورية وعرض تدريجي
وإلغاء حقيقي واسم مطبّع، وترجمة بإلحاق متأخر وعزل مضيف وتصفير لكل
عنوان وحالة مرئية في اللوحة. معه إصلاحات التنقل الثلاثة (سهم بلا
تركيز يُستهلك مع استعادة مرئية، مهلة رتيبة لهبوط التركيز، مسح رأس
شبكة بلا حد). `test/suites.txt` كان 64 مجموعة عند صدور هذا الإصدار.
كتالوج جاهز/تحديث ذاتي/إذن تثبيت/شعارات فرق/اشتراك خارجي،
targetSdk 36 وAAB — أصول وخصوصية في [`docs/play/`](docs/play/README.md).
لا رفع Play في هذا البناء؛ الإنتاج قرار المالك وحده.

**v1.138 (139)** — دمج فرع Arena (أمن/أداء/صدق + إصلاح صفحة البث)
إلى main بأمر المالك 2026-12-29، مع إصلاح فشل البوابة الثمانية بصدق
(عيبا اختبار، تعليقات عربية لا واجهة، تثبيتات نصية واكبت نقل القواعد
إلى سياسات نقية، وشارة «مباشر» محلية في بطاقة المباراة). البوابة
14/14 خضراء محليًا قبل البناء. لا رفع Play في هذا البناء؛ الإنتاج
قرار المالك وحده، وحكمه بريموت تلفازه هو الإثبات الميداني.

**توحيد الفروع في main (2026-12-29، بأمر المالك):** `main` هو الفرع
الأساسي الوحيد. دُمج تحديثا Dependabot (Actions + Robolectric 4.18.1)
ونُقل محتوى `potential-journey` الفريد (حالات تحميل/خطأ/إعادة محاولة
في الدليل وتفاصيل المسلسلات) يدويًا فوق main الحالي، بوابة خضراء بعد
كل خطوة. الفروع القديمة المتجاوَزة أُرشفت بوسوم `archive/*` ثم حُذفت
حتى لا يختلط التعديل؛ وسم ما قبل التوحيد:
`archive/pre-branch-merge-20261229`.

### ما أُصلح في مراجعة 2026-12-28

مراجعة كاملة للمستودع أنتجت هذه الإصلاحات (كلها في هذا الفرع):

* **موافقة التشخيص:** كان فتح صفحة التشخيص يكتب `telemetry=1` عند غياب
  الإعداد، أي أن التنقّل منح الموافقة. صار هناك آلة حالة نقية
  `TelemetryConsentPolicy` + مجموعة `TelemetryConsentTest`؛ «لم يُجب» = **مطفأ**
  في كل الشاشات، والصفحة تسأل مرة بدل أن تُجيب.
* **مفتاح نكهة Play:** `Distribution.PLAY` كان يُقرأ بالانعكاس مع
  `catch (Throwable) -> false`، أي أن أي كسر في القراءة يعيد تفعيل الكتالوج
  المجاني والتحديث الذاتي وشعارات الفرق **مجتمعة** في نسخة المتجر. صار ثابت
  وقت الترجيح + فحص بوابة يمنع رجوعه.
* **`supabase/`:** كان `SECURITY.md` و`SbConfig.java` يستشهدان بملف DDL غير
  موجود (وباسمين مختلفين لنفس الجداول). أُضيف
  `layali-supabase-schema.sql` و`layali-telemetry.sql` — **مُعاد بناؤهما من
  نداءات العميل لا منسوخين من الإنتاج**، مع قائمة تحقق إلزامية بمقارنتهما
  بالمشروع الحي قبل التطبيق.
* **ML Kit:** مزوّد التهيئة محذوف من المانيفست منذ «إثبات التكافؤ»، بينما
  `PlotTranslator` يبتلع الخطأ ويعيد النص الأصلي — فشل التهيئة كان لا يمكن
  تمييزه عن «لا حاجة لترجمة». أُضيفت تهيئة صريحة في `ItpvApp` عبر `MlKitInit`
  (نسخة لكل نكهة) + عدّادات فشل مرئية في التشخيص.
* **الذاكرة:** `BrowseActivity` يحتفظ بقوائم 35k/71k في حقول `static` بلا أي
  مسار مسح، بينما كان تعليق `onTrimMemory` يقول إنها تُحرَّر تحت الضغط. أُضيف
  `clearListCaches()` وربطها بالضغط الحقيقي، مع تراتّب صحيح للمستويات
  (`MemoryTrimPolicy`) لأن أندرويد 14 توقّف عن إرسال مستويات RUNNING_*.
* **تصغير `kindReady()`:** كان يستعلم `COUNT(*)` على 272k صطر **مع كل صفحة
  تمرير**. صار ذاكرة تُبطَل عند الكتابة.
* **تجزئة/b64/bصمات:** `SecureRandom` مشترك بدل instance لكل تشفير، جدول
  base64 مبني مرة واحدة، وفشل البصمة لم يعد يتساوى مع بصمة فارغة
  (`isValidDigest`) — كان يعني «لا تغيير» فيمنع رفع المزامنة صامتًا.
* **وثائق:** `docs/BUILD.md` كان يخالف الكود في ستة مواضع (R8 «مطفأ» وهو مفعّل
  منذ v1.105، SDK 34 بدل 36، أسماء مهام ما قبل النكهات، أعداد البوابة، وصف CI،
  الخط اليدوي كخط إصدار). صُحّح مع `SECURITY.md` (خوارزمية الـPIN، حالة l2،
  الإصدار) و`ARCHITECTURE.md` (تسعة أصناف موثّقة ولا وجود لها) و`PRIVACY.md`
  (مكان التخزين) و`docs/play/` (الموانع الفعلية المتبقية).
* **الهندسة الصغيرة:** سباق `check-then-set` في `UpdateChecker`/`Telemetry`،
  التقاط Activity في خيوط الشبكة، `new Thread` لكل حفظ تقدّم (صار عاملا مشتركا
  FIFO)، و`postDelayed` غير موثّقة.

غير مثبت بعد، ولا يُدّعى غيره:

- **تثبيت v1.135 على الهاتف** — لم يظهر على ADB صباح 2026-12-26.
- حكم المالك بريموته في الاستعمال الطويل — هو البوابة الحاسمة.
- أول دخول بارد لقسم أثناء تحديث الكتالوج ما زال بطيئًا بشاشة سوداء؛
  الانتقال الدافئ سريع.
- **الـ DDL المضاف في `supabase/` مُعاد بناؤه من نداءات العميل، وليس نسخة من
  المشروع الحي.** يجب مقارنته بالمخطّط الفعلي قبل لصقه (قائمة التحقق داخل كل
  ملف). لا يمكن لأي وكيل التحقق من RLS من هنا.
- **ترجمة الملخصات (ML Kit) في بناء Gradle غير مثبتة على جهاز.** الإصلاح يجعل
  الفشل مرئيًا، لكنه لا يثبت النجاح.
- **E2E مطفأ** وجدول `layali_account_keys` يحتاج لصقًا في Supabase؛
  تفعيله قرار المالك وحده.
- لا إصدار عام ولا نشر متجر بعد.

### خارطة الطريق

- [ ] إثبات v1.135 على الهاتف (لمس + لقطات بجانب النموذج المعتمد)
- [ ] تسريع أول دخول بارد أثناء تحديث الكتالوج
- [ ] تفعيل E2E بعد لصق SQL وتجربة جهازين كاملة
- [ ] هجرة Compose صفحة صفحة فوق النواة (الإعدادات أول إثبات ناجح)
- [ ] إعداد هاتف برمز QR كمرحلة مستقلة لاحقة
- [ ] قرار النشر العام (متجر/إصدارات) — للمالك وحده

## المساهمة

المستودع منشور للاطّلاع؛ المساهمة بإذن المالك. إن أردت المساهمة:

1. افتح Issue يصف المشكلة أو الاقتراح قبل كتابة كود كبير.
2. حافظ على الهوية: أسود/ذهبي، بلا إطار أصفر، RTL من الجذر، أرقام
   غربية، عربي/إنجليزي فقط.
3. كل قرار تنقّل/تشغيل جديد يدخل كسياسة نقية مع اختبارها في البوابة.
4. لا أسرار ولا مفاتيح ولا بيانات مصادر حقيقية في أي commit.
5. شغّل `tools/run-tests.sh` قبل الدفع — البوابة يجب أن تبقى خضراء.

للإبلاغ عن ثغرة: راجع [`SECURITY.md`](SECURITY.md) — يتضمّن نموذج
التهديد والحدود المقصودة والقواعد التي لا يجوز كسرها.

الخطوات التفصيلية (بيئات، أوامر، ما لا يجوز لمسه، وقائمة ما قبل الرفع):
[`CONTRIBUTING.md`](CONTRIBUTING.md) · مُلخّص المالك: [`.github/CODEOWNERS`](.github/CODEOWNERS).

## الترخيص وتنبيه المحتوى

جميع الحقوق محفوظة © 2026 Layali TV. **المستودع ليس مفتوح المصدر** ولا يحمل
ترخيص OSI: الكود منشور للاطّلاع وإبلاغ العلل واقتراح تغييرات، ولا يمنحك ذلك
حق إعادة التوزيع أو الاشتقاق أو إزالة الهوية. النص الكامل (وما يُمنح فعلًا عند
قبول مساهمتك، وبلا CLA أو DCO): [`PROPRIETARY-NOTICE.md`](PROPRIETARY-NOTICE.md).
اعتمدت هذه الصيغة في مراجعة 2026-12-28 لأن المستودع كان بلا أي بيان ترخيص،
فكان كل قارئ يفترض شيئًا مختلفًا.

التطبيق مشغّل محايد لا يستضيف ولا يوفّر أي محتوى؛ أسماء القنوات
والشعارات والملصقات الظاهرة في اللقطات ملك لأصحابها وتأتي من مصادر
المستخدم. استخدامك لمصدر ما مسؤوليتك وحدك.

## الشكر

Media3/ExoPlayer · ML Kit Translate · خط Almarai · Supabase.
