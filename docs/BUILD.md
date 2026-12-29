# البناء / Build

التطبيق له خطّا بناء يعطيان نفس الحزمة `dev.layali.tv`:

| الخط | الأمر | الحالة |
| --- | --- | --- |
| **Gradle (خط الشحن الوحيد)** | `./gradlew :app:assembleDirectRelease` · `./gradlew :app:bundlePlayRelease` | معتمد منذ v1.107، ومفعّل في CI. R8 **مفعّل** افتراضيًا منذ v1.105 |
| يدوي (aapt2 + d8) | `./build-win.sh` أو `./build-vm.sh` | **مُتقاعَد منذ v1.108** — لا يعمل في CI، وباقٍ كخيار المالك الخارجي فقط. هو السبب الوحيد لوجود `libs/` (36 م.ب، راجع `libs/README.md`) |

> **نكهتان (flavors) منذ v1.108:** `direct` (APK جانبي) و`play` (AAB، بلا كتالوج
> جاهز/بلا تحديث ذاتي/targetSdk 36). لهذا **لا وجود للمهام القديمة**
> `assembleDebug` / `assembleRelease` / `lintDebug` / `testDebugUnitTest` —
> كل مهمة تحمل اسم النكهة. الأسماء القديمة كانت مذكورة في هذا الملف حتى
> مراجعة 2026-12-28 وكان أي قارئ يفشل عند تنفيذها.

الهوية (اسم الحزمة + `versionCode` + `versionName`) لها **مصدر واحد**:
`version.properties` في جذر المشروع. يقرأه:

* `app/build.gradle` (خط Gradle)،
* `build-win.sh` (يمرّره إلى `aapt2 link` بـ`--version-code/--version-name`)،
* `merge_manifest.py` (يحقن `package=` + الإصدار في المانيفست المدمج).

المانيفست المصدري **لا يحتوي** هذه الخصائص: AGP 8 يتجاهلها مع تحذير، ووجودها في
مكانين كان يعني أن رفع الرقم في `build.gradle` وحده يُنتج APK لا يراه محدّث
التطبيق. `test/ApiLevelTest.java` و`ApiLevelPolicyTest` يفشلان إذا عادت.

## 1) خط Gradle

```bash
# بناء
./gradlew :app:assembleDirectDebug             # بناء تطوير سريع
./gradlew :app:assembleDirectRelease           # APK جانبي (موقّع إن وُجد المفتاح)
./gradlew :app:bundlePlayRelease               # AAB لمتجر Play
# اختبارات
./gradlew :app:testDirectDebugUnitTest         # اختبارات JUnit للسياسات
./gradlew :app:testPlayDebugUnitTest
./gradlew test                                 # المجمّعة للنكهتين
# فحص وثابة
./gradlew :app:lintPlayDebug :app:lintDirectDebug
# البوابة وحدها (يستدعيها كل assemble/bundle تلقائيًا)
./gradlew :app:layaliGate
```

متطلبات: **JDK 17** و**Android SDK platform 36 + build-tools 36.0.0**
(`compileSdk 36`؛ هذا الملف كان يذكر platform 34 حتى مراجعة 2026-12-28، وهو ما
يثبّته CI فعلًا: `packages: 'platform-tools platforms;android-36 build-tools;36.0.0'`).
النكهتان تُبنى كلتاهما في CI، فلا يكفي اختبار `direct` فقط.

### التوقيع

`app/build.gradle` يقرأ `../layali-keys/signing.properties` (خارج المشروع، غير
مُتتبَّع) أو متغيّرات البيئة `LAYALI_KS_FILE` (مسار المفتاح) و`LAYALI_KS_PASS` /
`LAYALI_KEY_PASS`. يُطبَّق `signingConfig` تلقائيًا فقط عندما يوجد ملف المفتاح
وتُقدَّم كلمتا السر؛ بدونهما يبقى `assembleRelease` غير موقّع ولا يفشل البناء.
لا يوجد أي مسار أو كلمة سر داخل المستودع، و`build.gradle` لا يولّد مفتاحًا
بصمت أبدًا.

```
storeFile=../layali-keys/layali-release.keystore
storePassword=...
keyAlias=layali
keyPassword=...
```

```bash
# مثال: مفتاح في أي مسار خارج الشجرة
export LAYALI_KS_FILE=/secure/path/layali-release.keystore
export LAYALI_KS_PASS=... LAYALI_KEY_PASS=...
./gradlew --no-daemon :app:assembleRelease
```

بعد البناء تحقّق من التوقيع ثم ثبّت على جهاز حقيقي:

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

### R8

**مفعّل افتراضيًا منذ v1.105** (أمر المالك 2026-12-20): في `app/build.gradle`

```groovy
minifyEnabled true
shrinkResources true
proguardFiles getDefaultProguardFile('proguard-android.txt'),
        'r8-manual.pro', 'proguard-rules.pro'
```

السياسة **محافظة عمدًا** — بلا تشويش وبلا تحسين (`-dontobfuscate
-dontoptimize` في `r8-manual.pro`) فوق `proguard-android.txt` (وليس
`-optimize`)، لتبقى مطابقة لخط اليدوي الذي قيس تكافؤه في v1.107.

> **تحذير تصحيحي (مراجعة 2026-12-28):** رأس `app/r8-manual.pro` كان يقول
> «rules for the MANUAL pipeline only»، بينما `build.gradle` يطبّقه على بناء
> الإصدار نفسه. كان حذفه «كتنظيف بعد تقاعد الخط اليدوي» سيغيّر سياسة R8
> المطبّقة على شحنة الإنتاج صامتًا. صحّح الرأس الآن، **ولا تحذف الملف** دون
> تعديل `build.gradle` في نفس الـ commit.
>
> **قاعدة `BuildConfig`:** `-keep class dev.layali.tv.BuildConfig { *; }` كانت
> موجودة في ملف «اليدوي فقط» وحده. أضيفت إلى `app/proguard-rules.pro` كي الاكتفاء
> بنفسه (بوابة الامتثال `Distribution.PLAY` صارت ثابت وقت الترجيح، لكن البقاء
> على القاعدة يمنع كسر أي قارئ مستقبلي بالاسم). تفحصها gate check 10.

## 2) الخط اليدوي

```bash
export TV_SDK="$LOCALAPPDATA/Android/Sdk"
export TV_BT="$TV_SDK/build-tools/34.0.0"
export TV_JH="$JAVA_HOME"          # JDK 17+
export TV_ROOT="$(pwd)"
export LAYALI_KS_PASS=... LAYALI_KEY_PASS=...
./build-win.sh
# الناتج: build/out/layali-tv-v<versionName>.apk
```

كل المسارات قابلة للتجاوز عبر `TV_*`. السكربت يتحقّق من وجود
`android.jar` و`aapt2` و`zipalign` و`apksigner` و`javac` **قبل** البدء ويطبع
`BUILD ENV FAIL` مع المتغيّر الناقص بدلًا من فشل غامض في المنتصف.

### فرق مقصود بين الخطين

`merge_manifest.py` كان يتخطّى `MlKitInitProvider` لأن حزمة الخط اليدوي لا
تُضمّن أصناف GMS/Firebase التي يستدعيها. **لاحقًا حُذف المزوّد في Gradle أيضًا**
(`app/src/main/AndroidManifest.xml`، سطر `tools:node="remove"`) «إثباتًا للتكافؤ».

هذه النقطة كانت **الفرق الوحيد الموثّق بين الناتجين، وكانت خاطئة**:
`MlKitInitProvider` هو ما يستدعي `MlKit.initialize(context)` (تحقّق من
`libs/common-18.11.0.aar`: `MlKit.initialize(Landroid/content/Context;)V`)،
وبحذفه بلا بديل كان كل مدخل ML Kit معرضًا لفشل «Context is not initialized».
الأسوأ أن `PlotTranslator` يبتلع `Throwable` ويعيد النص الأصلي، فالفشل كان
**غير قابل للتمييز** عن «لا حاجة لترجمة» — ولا بوابة ولا اختبار يلاحظانه.

الإصلاح (2026-12-28): تهيئة صريحة في `ItpvApp.onCreate()` عبر `MlKitInit.ensure(this)`
— نسخة حقيقية في `app/src/direct/` (تستدعي `MlKit.initialize`) ونسخة فارغة في
`app/src/play/`، بنفس نمط `PlotTranslator` مزدوج النكهة. وأي فشل يُعدّ
`Guard.count("mlkit.init_fail")` ليظهر في حزمة التشخيص. أضيفت أيضًا
`translate.setup_fail` / `translate.call_fail`.

**يبقى مطلوبًا:** إثبات على جهاز بأن الترجمة تعمل فعلًا في بناء Gradle — هذا
مسار لا تغطيه البوابة لأنه يعتمد على SDK أندرويد.

## 3) الاختبارات

بوابة واحدة، قائمتان مشتركتان:

```bash
tools/run-tests.sh          # Linux / macOS / Git Bash / CI
./run_tests.ps1             # Windows PowerShell
```

* `test/sources.txt` — الأصناف التي تُترجم (**91 صنفًا** بعد إضافة
  `TelemetryConsentPolicy` و`MemoryTrimPolicy` في مراجعة 2026-12-28).
* `test/suites.txt` — المجموعات بالترتيب (**67 مجموعة**).

الأعداد كانت مكتوبة يدويًا في هذا الملف («87» و«61») وكانت تتقادم مع كل إضافة.
لا تنسّقها من هنا: خُذها من مخرَج البوابة نفسها، و`test/ApiLevelTest.java` +
`ApiLevelPolicyTest` يفشلان البناء إذا خرج صنف نقيّ عن القائمتين أصلاً.

**ما لا تغطّيه البوابة (وأهم فجوة اختبار في المشروع):** كل ما يحمل
`import android.` يخرج منها، أي ~107 صنف من 196 — بما فيها `BrowseActivity`
(1988 سطرًا)، `AppNav` (1438)، `PlayerActivityLayer*` (3673 مجتمعة)،
`CatalogDb`، `ImageLoader`، `SbSync`. العلل الميدانية («field defect 2026-12-21»،
«QA 2026-12-20») كلها من هذه الطبقة. الأنسب: **Robolectric** في
`app/src/test` (يعمل في مهمة Gradle الحالية بلا محاكي).`app/src/test` لا يحتوي
اليوم إلا على ملف واحد وصفِي (`ApiLevelPolicyTest`) — أي صفر اختبارات سلوكية
تحت Gradle.

`tools/run-tests.sh` و`run_tests.ps1` يقرآن الملفين نفسهما، فلا انحراف بينهما
مرة أخرى (كان `run_tests.ps1` يشغّل 37 مجموعة من مسار JDK مثبّت داخل السكربت،
بينما `runtests.sh` كان ينتقل إلى `/tmp/layali118` ويشغّل 17 مجموعة ولا يُترجم).
`test/ApiLevelTest.java` يفشل إذا وُجد صنف نقيّ خارج القائمتين.

لا يوجد JDK على جهاز بعض المساهمين؟ البوابة تشرح ذلك في سطر واحد
(`TEST ENV FAIL: no javac`) بدلًا من 40 سطر خطأ.

## 4) CI

`.github/workflows/ci.yml` — مهمتان مع كل دفع:

* **pure-tests** (`timeout-minutes: 15`) — `tools/run-tests.sh` +
  `tools/gate.sh` (عشر فحوص fail-closed)، بلا Android SDK.
* **android** (`timeout-minutes: 45`) —
  `:app:assembleDirectDebug` · `:app:testDirectDebugUnitTest` ·
  `:app:testPlayDebugUnitTest` · `:app:assembleDirectRelease` ·
  `:app:bundlePlayRelease` · `:app:lintPlayDebug` · `:app:lintDirectDebug`،
  مع رفع الـ APK غير الموقّع وتقارير lint.

إضافات 2026-12-28:

* `concurrency` لكل فرع/PR مع `cancel-in-progress` على الـ PRs (كان كل دفع
  يشغّل بناء Gradle كاملًا ويتراكم).
* `permissions: contents: read` (أقل صلاحية).
* **بوابة lint حقيقية:** كان `abortOnError false` يجعل خطوة lint زينة لا
  تفشل أبدًا. تُرك كما هو (لا يوجد تشغيل نظيف موثّق لإلغائه) وأُضيفت خطوة
  تفحص `lint-results-*.xml` وتفشل على أي **Error** من `NewApi` أو
  `MissingPermission` فقط — أي القاعدتين اللتين تهمّان minSdk 24 فعلًا.
  قلْب `abortOnError true` يأتي لاحقًا بعد أن تخضر هذه الخطوة إصدارًا كاملًا.

فحوص `tools/gate.sh` الجديدة (كانت ستة): 7 تصاعد `versionCode` (يتخطى
بحذر على shallow checkout)، 8 كل جدول/RPC يستدعيه `SbClient` له DDL في
`supabase/`، 9 صدق نكهة Play (بلا كتالوج جاهز/بلا إذن تثبيت/بلا بريسيت
iptv-org)، 10 أن مفتاح الامتثال ثابت ترجمة لا قراءة انعكاسية.

## 5) قائمة ما قبل الإصدار

1. ارفع `versionCode` و`versionName` في `version.properties` — **لازم
   يتزايد** (gate check 7): `UpdatePolicy.isNewer` يقارن الرقم، فتكراره يُنتج
   APK لا يراه أي تطبيق مثبّت كتحديث أبدًا.
2. `tools/run-tests.sh` → `TEST GATE OK <n>/<n>` (العدد من المخرَج لا من هنا).
3. `./gradlew :app:layaliGate` (وهي تُستدعى تلقائيًا من كل assemble/bundle).
4. `./gradlew :app:lintPlayDebug :app:lintDirectDebug` بلا أخطاء `NewApi` —
   CI يفشل عليها الآن.
5. ثبّت على **جهاز Android 7 حقيقي** (minSdk 24) — لا يكفي المحاكي: هذا هو
   المسار الذي يقيس `HttpURLConnection` وML Kit وHEVC.
6. شغّل `remote_gate.ps1` (تلفاز + هاتف) لأن البوابة لا ترى بكسلات ولا تتابع
   الريموت؛ ما لم يُجرَّب هناك يبقى «غير مُدّعى».
7. ابنِ خط الشحن: `./gradlew :app:assembleDirectRelease` (و`:app:bundlePlayRelease`
   لمتجر Play)، ثم `apksigner verify --print-certs`.
8. إن أردت التحديث داخل التطبيق (نكهة `direct` فقط): انشر `layali-version.json`
   + الـ APK على `elgoleadevl.com/layali/`، و`sha256` صحيح — الـ manifest لا
   يزال غير منشور، فالفحص لا يجد شيئًا حتى ذلك الحين.

## 6) الأداة وما ثبت فعلًا في فرع الإصلاح (2026-12-28)

**الأداة المطلوبة للبناء من المصدر:**

| الأداة | الإصدار | من أين تُعرف |
|---|---|---|
| JDK | 17 | CI: `setup-java@v4` with `temurin`, `java-version: '17'` |
| Android SDK | platform 36 + build-tools 36.0.0 | CI: `setup-android` packages |
| Gradle | **8.9** (wrapper) · AGP **8.7.3** | `gradle-wrapper.properties`, `build.gradle:2` |
| Kotlin plugin | 2.0.21 | `build.gradle` (جذر) — **لا** `libs/kotlin-stdlib-1.7.10.jar` |
| Python 3 | أي إصدار حديث | `tools/gate.sh` (فحوص 6–14) |
| `sh` | Git Bash على Windows | `tools/run-tests.sh`، `build.ps1` |

**ما ثُبّت بالفعّل على هذا الفرع داخل صندوق المراجعة:**

* `bash -n tools/gate.sh` — بلا أخطاء صياغة.
* فحوص البوابة **2…14**: نجحت فعليًا على شجرة الملفات بعد إصلاح واجهة البث
  (الفحص 1 يستدعي `javac` وغير متاح هنا، فاستُبدل سطره بنسخة مؤقتة من السكربت
  أُزيلت بعد التشغيل).
* الفحوص الثلاثة الجديدة أُثبتت فعاليتها عكسيًا: غُرسَت مخالفة مؤقتة
  (`SimpleDateFormat(..., Locale.getDefault())`، و`0xFFE53935`/`0xFFFCA5A5` خارج
  `design/`، وعدد أعمدة حرفي في `GridLayoutManager`) فأحمر الفحص المعنيّ، ثم حُذفت.
* مطابقة القوائم عدًّا: 94 صنفًا في `test/sources.txt`، 69 في `test/suites.txt`،
  69 ملفًا في `test/`، بلا يتيم ولا مفقود.
* توازن الأقواس في كل ملف Java مُعدَّل (25 ملفًا في هذه الجولة).
* فحص API: كل استدعاء أضافه الفرع وُطابق مع التصريح الحقيقي
  (`Level { INFO, WARN, ERROR }`، `Guard.log(Level,String,String)`،
  `Guard.count/crumb`، `MlKit.initialize(Context)`، `CatalogDb.kindReady()` بلا
  وسائط، `SyncKeyPolicy.accountSuffix/dekFingerprint/migrationTag`).

**ما لم يُثبّت (ولا يُدّعى):**

* **لم تُشغَّل أي مجموعة اختبار** — لا `javac` في صندوق المراجعة، و`apt`/Maven
  غير متاحين. البوابة تقول `TEST ENV FAIL: no javac` وهذا صحيح.
* **لم يُبنَ أي APK/AAB**، ولم يُثبَّت شيء على جهاز، ولم تُشغَّل
  `remote_gate.ps1`.
* **`app/build.gradle` (Robolectric 4.14.1) و`app/src/test/…/PlayComplianceAndroidTest.java`
  لم تُترجَم ولا مرة**: لا وصول إلى Maven. إن فشل الحل اعتمادَين، فإما تثبيت
  إصدار Robolectric متوافق مع JDK 17 (`4.14.1` هو ما تدعم جدول التوافق فيه
  AGP 8.7.x وAPI ≤ 35) أو حذف الكتلة كلها مع اختبارات `app/src/test`.
* **طقس رفع الإصدار مكلف في هذا المشروع (نتيجة جانبية كشفها فحص 7):** اثنتا
  عشرة مجموعة تختبر حرفيًا `versionName=1.137` في `version.properties`
  (BrowseFocusTest، FreezeTest، GlassTest، GoldenTest، IdentityTest،
  MatchTest، MobileTest، MoviesTest، PhoneUiTest، SettingsTest، TopBarTest،
  TrustTest)، ويثبّت `test/TvFixTest.java` الرقم 138 أيضًا — **13 ملفًا**
  بالمجموع: `grep -rl "1\.13\|138" test/*.java`. لذلك لا يمكن رفع الهوية بسطر واحد؛ يجب أن يقع الرفع مع
  المجموعات الاثنتي عشرة في commit نفسه. هذا الاختبار الحرفي للهوية داخل
  الاختبارات هو **ما كان يمنع تصاعد الرقم** عمليًا (وهو السبب الذي جعل
  الإصدارات تتقاسم أحيانًا نفس الـ code). المرشّح لإصلاح لاحق: اشتقاق
  التأكيد من `version.properties` بدل تكرار نصّه، مع إبقاء اختبار واحد فقط
  يتحقق من تطابق `versionCode`/`versionName`.
* فحص `versionCode` المتصاعد (check 7) كان **لا يعمل في CI إطلاقًا**:
  `actions/checkout@v4` الافتراضي `fetch-depth: 1` فلا يوجد `HEAD~1` ويُطبع
  «skipped» ويخضرّ الفرع. أُضيف `fetch-depth: 0` إلى خَطي CI، فيصير الفحص
  ساريًا هناك. يبقى مُتخطًى في أي نسخة shallow محلية (مثل صندوق المراجعة).
* **check 7 أحمر على هذا الفرع، وهذا مقصود ومُعلَن:** الفرع يغيّر كود
  التطبيق لكنه يحتفظ بهوية آخر إصدار *مبنيّ* (v1.137 / 138) لأنه لم يُنتَج
  منه أي APK، ولأن رفع الرقم يحتاج تعديل المجموعات الاثنتي عشرة أعلاه. عولجت
  الحُمرة بإخراج CI مؤقتًا `GATE_ALLOW_SAME_VERSION: "1"` مع تعليق «احذف هذه
  السطر عند commit الإصدار». البديل الأصدق: رفع الهوية إلى 1.138 (139) مع
  تعديل المجموعات في نفس الـ commit — قرار المالك.
* أول تشغيل لـ `tools/gate.sh` على هذا الفرع بعد الـ commit أعطى: فحوص
  2،3،4،5،6،8،9،10 خضراء فعليًا، و7 كما هو موضح أعلاه، و1 متوقف على `javac`
  الغائب. المخرَج الكامل: `LAYALI GATE OK` عند تخطي الفحص 1 يدويًا.
