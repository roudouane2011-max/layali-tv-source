# البناء / Build

التطبيق له خطّا بناء يعطيان نفس الحزمة `dev.layali.tv`:

| الخط | الأمر | يُستخدم لـ |
| --- | --- | --- |
| Gradle (قياسي) | `./gradlew assembleRelease` | CI، التطوير، R8 + shrinkResources، lint |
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
./gradlew assembleRelease          # R8 + shrinkResources + توقيع
```

متطلبات: JDK 17، Android SDK platform 34، build-tools 34.

### التوقيع

`app/build.gradle` يقرأ `../layali-keys/signing.properties` (خارج المشروع، غير
مُتتبَّع) أو متغيّرات البيئة `LAYALI_KS_PASS` / `LAYALI_KEY_PASS`. لا يوجد أي
مسار أو كلمة سر داخل المستودع، و`build.gradle` لا يولّد مفتاحًا بصمت أبدًا.

```
storeFile=../layali-keys/layali-release.keystore
storePassword=...
keyAlias=layali
keyPassword=...
```

### R8

الخطّان يُصغّران الآن:

| الخط | السياسة | الملف |
| --- | --- | --- |
| Gradle | `minifyEnabled true` + `shrinkResources true` + الملف القياسي `proguard-android-optimize` | `app/proguard-rules.pro` |
| اليدوي | R8 بوضع «تقليص فقط»: `-dontobfuscate` + `-dontoptimize` (تُزال الأكواد الميتة فقط، لا يُعاد تسمية شيء) | `app/proguard-rules.pro` + `app/r8-manual.pro` |

لماذا وضعان؟ خط Gradle يملك AGP الذي يولّد قواعد الحفظ الأساسية؛ والخط اليدوي
لا يملكها، وهو الخط الذي يُصدر APK فعليًا — فسياسة محافظة فيه أفضل من مفاجأة
في الإصدار.

للخروج من التقليص مؤقتًا: `TV_R8=0 ./build-win.sh` (يبني بـ`d8` بلا تقليص).
إن غاب ثنائي `r8` من build-tools يفشل البناء برسالة صريحة بدلًا من إنتاج APK
غير مُقلَّص بصمت.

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

* `test/sources.txt` — الأصناف التي تُترجم (72 صنفًا، منها `StalkerClient` و`StremioClient`).
* `test/suites.txt` — المجموعات بالترتيب (47 مجموعة).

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
2. `tools/run-tests.sh` → `TEST GATE OK 47/47`.
3. `./gradlew :app:lintDebug` بلا أخطاء `NewApi`.
4. `./build-win.sh` وثبّت على جهاز Android 7 حقيقي (minSdk 24) — لا يكفي المحاكي.
5. انشر `layali-version.json` + APK على `elgoleadevl.com/layali/` إن أردت
   تفعيل التحديث داخل التطبيق.
