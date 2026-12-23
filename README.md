# Layali TV — ليالي TV

مشغّل IPTV لأندرويد / أندرويد TV بواجهة عربية أولًا (RTL كامل)، يعمل على
أجهزة TV الرخيصة بلا GMS كما يعمل على الهاتف بنفس الحزمة.

`versionCode 112` · `versionName 1.111` · `minSdk 24` · `targetSdk 34` · Java 17

> **لا يأتي التطبيق بأي قنوات أو أفلام.** كل المحتوى يأتي من مصدر يضيفه المستخدم:
> قائمة M3U، حساب Xtream-Codes، بوابة Stalker (MAC)، أو إضافة Stremio.

## المزايا

* **مصادر متعدّدة في كتالوج واحد** — M3U / Xtream / Stalker / Stremio، مع دمج
  موحّد (`unified_key`) وإزالة تكرار وتقييم صحة لكل مصدر (`SourceHealth`).
* **واجهة تلفاز حقيقية** — شريط علوي عائم، Hero يغطّي الشاشة، صفوف ملصقات،
  تنقّل D-pad كامل مع RTL/LTR صحيحين (لا ينعكس الريموت مع تغيير اللغة).
* **واجهة هاتف** — شريط سفلي، لمس وسحب، نفس الشيفرة (`UiAdaptive` يختار).
* **مشغّل Media3/ExoPlayer** — تبديل قنوات فوري، تثبيت التوقّف، ترجمات
  OpenSubtitles، اختيار جودة، مؤقّت نوم.
* **دليل برامج (EPG)** — تحليل XMLTV، شريط الآن/التالي، جدول القناة.
* **ملفات شخصية + PIN** — 5 محاولات ثم قفل متضاعف (30 ثانية → 15 دقيقة)،
  وملف أطفال يقيّد الإعدادات والمصادر.
* **مزامنة اختيارية** — المفضلة والتقدّم والإعدادات بين الأجهزة عبر Supabase،
  مع حقرنة تلفاز↔هاتف برمز 6 أرقام (مشفّر، مرة واحدة).
* **حارس تشخيص** — يلتقط التجمّد والانقطاع ويحوّله إلى سبب مقروء، مع تنقية
  كل بيانات الاعتماد (`Redactor`) قبل أي سجل أو تصدير.
* **تحديث داخل التطبيق** — HTTPS فقط في كل خطوة، تحقّق sha256 + شهادة التوقيع
  قبل تسليم الـ APK لمثبّت النظام.

## البناء السريع

```bash
# الخط القياسي (Gradle) — يحتاج JDK 17 + Android SDK 34
./gradlew assembleDebug
./gradlew assembleRelease          # تصغير R8؛ يوقّع فقط عند توفر مفتاح الإصدار

# الخط اليدوي (بلا Android Studio)
./build-win.sh                     # Windows/Git Bash
./build-vm.sh                      # Linux
```

الهوية (`versionCode`/`versionName`/اسم الحزمة) في **`version.properties`** فقط،
يقرأها Gradle والخط اليدوي معًا. التفاصيل: [`docs/BUILD.md`](docs/BUILD.md).

## الاختبارات

```bash
tools/run-tests.sh        # Linux/macOS/CI — بوابة المجموعات النقيّة، بلا Android SDK
./run_tests.ps1           # Windows
./gradlew test            # اختبارات JUnit للسياسات
```

القوائم في `test/sources.txt` و`test/suites.txt`، يشترك فيها الجميع.
`test/ApiLevelTest.java` يمنع أصناف API 26+ (minSdk 24)، ويمنع خروج أي صنف نقيّ
عن البوابة، ويمنع تكرار مصدر الإصدار.

## الهيكل

```
version.properties              مصدر الهوية الوحيد
app/src/main/java/dev/layali/tv/  النواة النقيّة + الواجهة + الحارس
app/src/main/res/               strings (en + ar، تكافؤ كامل)، أيقونات، خطوط
test/                           اختبارات Java نقيّة + قوائم البوابة
tools/run-tests.sh              بوابة الاختبار الموحّدة
docs/                           BUILD · ARCHITECTURE · PRIVACY · تقرير التنقّل
```

تفاصيل أعمق: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) ·
[`docs/PRIVACY.md`](docs/PRIVACY.md) ·
[`docs/TV-NAV-UX-REPORT-AR.md`](docs/TV-NAV-UX-REPORT-AR.md)

## الأمان

راجع [`SECURITY.md`](SECURITY.md) — يتضمّن نموذج التهديد، والحدود المقصودة
(HTTP لمزوّدي IPTV، حدود تشفير المزامنة)، والقواعد التي لا يجوز كسرها.

## الترخيص

جميع الحقوق محفوظة © 2026 Layali TV. الكود منشور للاطّلاع والمساهمة بإذن
المالك؛ لا يُعاد توزيعه أو نشره كتطبيق مستقل. راجع [`SECURITY.md`](SECURITY.md)
للإبلاغ عن الثغرات.

## الشكر

Media3/ExoPlayer · ML Kit Translate · خطّا Cairo وAlmarai · Supabase.

## سجل مراجعة المساعد

**مراجعة وتعديلات المساعد — 2026-12-23**

* توثيق إصلاح حالة التحميل وإعادة المحاولة في دليل البرامج وتفاصيل المسلسلات.
* تحديث رقم الإصدار أعلاه ليتطابق مع `version.properties`.
* توضيح أن إعداد Gradle الحالي يفعّل R8 وتقليص الموارد في إصدار Release، وأن
  توقيع الإصدار مشروط بوجود مفتاح المالك.

لم تُراجع الواجهة بصريًا على جهاز Android في هذه الجلسة؛ فحوص Gradle تحتاج إلى
تنزيل Android Gradle Plugin، ولم يكن الوصول إلى الشبكة متاحًا.
