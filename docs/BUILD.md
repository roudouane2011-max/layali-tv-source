# البناء / Build

التطبيق له خطّا بناء يعطيان نفس الحزمة `dev.layali.tv`:

| الخط | الأمر | يُستخدم لـ |
| --- | --- | --- |
| Gradle (قياسي) | `./gradlew assembleRelease` | CI، التطوير، lint (R8 مطفأ حتى المرحلة 4) |
| يدوي (aapt2 + d8) | `./build-win.sh` أو `./build-vm.sh` | إصدار المالك على جهاز Windows بدون Android Studio |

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
./gradlew assembleDebug            # بناء سريع
./gradlew test                     # اختبارات JUnit (سياسة فقط، لا تحتاج جهازًا)
./gradlew lintDebug                # NewApi / MissingPermission
./gradlew assembleRelease          # توقيع (R8 مطفأ حتى إثبات المرحلة 4)
```

متطلبات: JDK 17، Android SDK platform 34، build-tools 34.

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

**مطفأ افتراضيًا في الخطين** حتى بناء المرحلة 4 التجريبي وإثباته على
تلفاز المالك وهاتفه (خطة دمج فرع Arena المرحلية). التفعيل التجريبي
الصريح فقط: `TV_R8=1 ./build-win.sh` مع ملفي `app/proguard-rules.pro`
و`app/r8-manual.pro` (يدخلان في المرحلة 4). البناء الافتراضي هو خط
`d8` غير المقلَّص المثبَت ميدانيًا.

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

`merge_manifest.py` يتخطّى `MlKitInitProvider` (مزوّد التهيئة التلقائية لـ ML Kit)
لأنّ حزمة الخط اليدوي لا تُضمّن أصناف GMS/Firebase التي يستدعيها، وقد تسبّب
انهيارًا على أجهزة TV بلا GMS. خط Gradle يبقيه. هذا موثّق هنا لأنّه الفرق
الوحيد المعروف بين الناتجين.

## 3) الاختبارات

بوابة واحدة، قائمتان مشتركتان:

```bash
tools/run-tests.sh          # Linux / macOS / Git Bash / CI
./run_tests.ps1             # Windows PowerShell
```

* `test/sources.txt` — الأصناف التي تُترجم (87 صنفًا، منها `StalkerClient` و`StremioClient`).
* `test/suites.txt` — المجموعات بالترتيب (61 مجموعة).

`tools/run-tests.sh` و`run_tests.ps1` يقرآن الملفين نفسهما، فلا انحراف بينهما
مرة أخرى (كان `run_tests.ps1` يشغّل 37 مجموعة من مسار JDK مثبّت داخل السكربت،
بينما `runtests.sh` كان ينتقل إلى `/tmp/layali118` ويشغّل 17 مجموعة ولا يُترجم).
`test/ApiLevelTest.java` يفشل إذا وُجد صنف نقيّ خارج القائمتين.

لا يوجد JDK على جهاز بعض المساهمين؟ البوابة تشرح ذلك في سطر واحد
(`TEST ENV FAIL: no javac`) بدلًا من 40 سطر خطأ.

## 4) CI

`.github/workflows/ci.yml`:

* **pure-tests** — `tools/run-tests.sh` (سريع، بلا Android SDK).
* **android** — `assembleDebug` + `testDebugUnitTest` + `lintDebug`.

## 5) قائمة ما قبل الإصدار

1. ارفع `versionCode` و`versionName` في `version.properties`.
2. `tools/run-tests.sh` → `TEST GATE OK 61/61`.
3. `./gradlew :app:lintDebug` بلا أخطاء `NewApi`.
4. `./build-win.sh` وثبّت على جهاز Android 7 حقيقي (minSdk 24) — لا يكفي المحاكي.
5. انشر `layali-version.json` + APK على `elgoleadevl.com/layali/` إن أردت
   تفعيل التحديث داخل التطبيق.
